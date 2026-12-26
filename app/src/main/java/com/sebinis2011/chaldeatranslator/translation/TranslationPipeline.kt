package com.sebinis2011.chaldeatranslator.translation

import com.sebinis2011.chaldeatranslator.inference.InferenceEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class TranslationInput(
    val text: String,
    val profile: ContentProfile = ContentProfile.DIALOGUE,
    val context: String? = null,
    val character: String? = null,
    val requestReview: Boolean = false,
    val maxTokens: Int = 1024
)

data class AssistantReview(
    val feedback: String,
    val completed: Boolean,
    val error: String? = null
)

data class TranslationOutput(
    val translation: String,
    val validation: ValidationResult,
    val review: AssistantReview? = null
)

/**
 * Orchestrates translation and an optional second-pass review using the same
 * InferenceEngine instance. The Mutex prevents concurrent use of one native
 * model/context and guarantees that review runs only after translation.
 *
 * Review is advisory: it never replaces or edits the translated text.
 *
 * When [atlasNames] is provided, canonical FGO proper nouns found in the
 * source (servants, craft essences, items, chapters, events, ...) are kept
 * verbatim in the translation and their absence is reported as a warning.
 */
class TranslationPipeline(
    private val engine: InferenceEngine,
    private val glossary: GlossaryDocument,
    private val atlasNames: AtlasNamesDocument? = null
) {
    private val inferenceMutex = Mutex()

    /**
     * Built once per pipeline from the Atlas Academy names (thousands of
     * entries); reused by every translation request.
     */
    private val atlasIndex: AtlasNamesIndex? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        atlasNames?.let { AtlasNamesIndex.from(it.entries) }
    }

    suspend fun translate(input: TranslationInput): TranslationOutput {
        require(input.text.isNotBlank()) { "El texto original está vacío." }
        require(input.maxTokens in 1..2048) { "El límite de tokens no es válido." }

        return inferenceMutex.withLock {
            // Only the names actually injected in the prompt may be checked
            // later: warning about a name the model was never shown would be
            // a false advisory.
            val properNouns = atlasIndex
                ?.find(input.text)
                ?.map { it.display }
                ?.take(AtlasNamesIndex.PROMPT_LIMIT)
                .orEmpty()
            val prompt = TranslationCore.buildPrompt(
                text = input.text,
                glossary = glossary,
                profile = input.profile,
                context = input.context,
                character = input.character,
                properNouns = properNouns
            )
            val translated = engine.translate(prompt, input.maxTokens).trim()
            require(translated.isNotEmpty()) { "El motor devolvió una traducción vacía." }

            val validation = TranslationCore.validate(
                input.text, translated, glossary, properNouns
            )
            val review = if (input.requestReview) {
                try {
                    val reviewPrompt = buildReviewPrompt(input, translated, validation)
                    val feedback = engine.translate(reviewPrompt, REVIEW_MAX_TOKENS).trim()
                    if (feedback.isBlank()) {
                        AssistantReview(
                            feedback = "",
                            completed = false,
                            error = "La revisión no devolvió observaciones."
                        )
                    } else {
                        AssistantReview(feedback = feedback, completed = true)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    AssistantReview(
                        feedback = "",
                        completed = false,
                        error = "No se pudo completar la revisión auxiliar."
                    )
                }
            } else {
                null
            }

            TranslationOutput(
                translation = translated,
                validation = validation,
                review = review
            )
        }
    }

    private fun buildReviewPrompt(
        input: TranslationInput,
        translated: String,
        validation: ValidationResult
    ): String = buildString {
        appendLine("REVISIÓN DE CALIDAD DE UNA TRADUCCIÓN DE FATE/GRAND ORDER")
        appendLine("Actúas como revisor lingüístico auxiliar. No vuelvas a traducir.")
        appendLine("Compara el original y la traducción buscando solo errores concretos.")
        appendLine("Revisa fidelidad, omisiones, añadidos, voz del personaje, tono y términos Fate.")
        appendLine("No inventes contexto ni marques preferencias estilísticas como errores.")
        appendLine("Si no encuentras un problema demostrable, responde exactamente: SIN OBSERVACIONES.")
        appendLine("Si encuentras problemas, enuméralos brevemente e incluye una corrección sugerida por problema.")
        appendLine("No reescribas la traducción completa y no cambies el texto original.")
        input.character?.takeIf { it.isNotBlank() }?.let { appendLine("Personaje: $it") }
        input.context?.takeIf { it.isNotBlank() }?.let { appendLine("Contexto: $it") }
        if (validation.errors.isNotEmpty()) {
            appendLine("Alertas deterministas del validador:")
            validation.errors.forEach { appendLine("- $it") }
        }
        if (validation.warnings.isNotEmpty()) {
            appendLine("Advertencias deterministas:")
            validation.warnings.forEach { appendLine("- $it") }
        }
        appendLine()
        appendLine("<source_text>")
        appendLine(input.text)
        appendLine("</source_text>")
        appendLine()
        appendLine("<candidate_translation>")
        appendLine(translated)
        appendLine("</candidate_translation>")
        append("INFORME DEL REVISOR:")
    }

    private companion object {
        const val REVIEW_MAX_TOKENS = 160
    }
}
