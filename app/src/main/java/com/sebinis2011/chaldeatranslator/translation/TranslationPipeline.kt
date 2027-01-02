package com.sebinis2011.chaldeatranslator.translation

import com.sebinis2011.chaldeatranslator.inference.InferenceEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class TranslationInput(
    val text: String,
    val profile: ContentProfile = ContentProfile.DIALOGUE,
    val context: String? = null,
    val eventProfile: FgoStoryProfile? = null,
    val character: String? = null,
    val requestReview: Boolean = false,
    /**
     * Upper bound for the tokens this segment may generate. When null the
     * pipeline derives a budget from the source length
     * ([TranslationCore.outputTokenBudget]) so a short dialogue line can never
     * inherit a minute-long 1024-token generation. Callers may still override it
     * for a known-to-be-large block.
     */
    val maxTokens: Int? = null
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
 */
class TranslationPipeline(
    private val engine: InferenceEngine,
    private val glossary: GlossaryDocument,
    private val atlasNames: AtlasNamesDocument? = null,
    /** Short prompt for on-device speed; drops style rules and story context. */
    private val compactPrompt: Boolean = false
) {
    private val inferenceMutex = Mutex()

    /**
     * Built once per pipeline from the Atlas Academy names (thousands of
     * entries); reused by every translation request.
     */
    private val atlasIndex: AtlasNamesIndex? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        atlasNames?.let { AtlasNamesIndex.from(it.entries) }
    }

    /** Translation that needs no inference, or null when the model has to run. */
    fun instant(text: String): String? = InstantTranslator.translate(text, glossary, atlasIndex)

    /**
     * Limpia artefactos de OCR antes de traducir. Aplica la misma barrera de
     * seguridad que la API: si la corrección no es fiable, devuelve el texto
     * OCR original, de modo que el corrector nunca invente contenido.
     */
    suspend fun correctOcr(text: String): String {
        require(text.isNotBlank()) { "El texto OCR está vacío." }
        return inferenceMutex.withLock {
            val prompt = TranslationCore.buildOcrCorrectionPrompt(text, glossary)
            val budget = TranslationCore.outputTokenBudget(text)
            val proposal = engine.translate(prompt, budget).trim()
            TranslationCore.sanitizeCorrection(text, proposal)
        }
    }

    suspend fun translate(input: TranslationInput): TranslationOutput {
        require(input.text.isNotBlank()) { "El texto original está vacío." }
        val maxTokens = input.maxTokens ?: TranslationCore.outputTokenBudget(input.text)
        require(maxTokens in 1..2048) { "El límite de tokens no es válido." }

        return inferenceMutex.withLock {
            val effectiveInput = input.copy(
                context = listOfNotNull(
                    input.context?.takeIf { it.isNotBlank() },
                    input.eventProfile?.prompt
                ).joinToString("\n\n").ifBlank { null }
            )
            val atlasMatches = atlasIndex?.find(input.text).orEmpty()
            val properNouns = atlasMatches
                .asSequence()
                .filter { it.entry.type == "servant" }
                .map { it.display }
                .distinct()
                .take(AtlasNamesIndex.PROMPT_LIMIT)
                .toList()
            val atlasReferences = atlasMatches
                .asSequence()
                .filter { it.entry.type != "servant" }
                .take(16)
                .map { match ->
                    val entry = match.entry
                    "tipo=${entry.type}; japonés=${entry.ja ?: "no disponible"}; " +
                        "inglés oficial=${entry.en ?: "no disponible"}"
                }
                .toList()
            val modelText = TermEnforcer.protect(
                TranslationCore.joinWrappedLines(effectiveInput.text),
                glossary,
                atlasMatches.filter { it.entry.type == "servant" }.take(AtlasNamesIndex.PROMPT_LIMIT),
            )
            val prompt = if (compactPrompt) {
                TranslationCore.buildCompactPrompt(modelText, glossary)
            } else TranslationCore.buildPrompt(
                text = modelText,
                glossary = glossary,
                profile = effectiveInput.profile,
                context = effectiveInput.context,
                character = effectiveInput.character,
                forcedGlossaryTermIds = effectiveInput.eventProfile?.glossaryTermIds.orEmpty(),
                properNouns = properNouns,
                atlasReferences = atlasReferences
            )
            val firstPass = engine.translate(prompt, maxTokens).trim()
            // Un modelo pequeño de traducción puede contestar al prompt con una
            // salida vacía o repitiendo el propio prompt (eco). Ambos casos se
            // tratan como fallo y se reintentan una vez con el disparo oficial
            // mínimo que documentan estos GGUF antes de descartar el segmento.
            val firstPassUsable = firstPass.isNotEmpty() &&
                !TranslationCore.isPromptEcho(firstPass) &&
                !TranslationCore.isDegenerateRepetition(firstPass)
            val rawTranslated = if (firstPassUsable) {
                firstPass
            } else {
                engine.translate(TranslationCore.buildFallbackPrompt(modelText), maxTokens)
                    .trim()
                    .takeUnless {
                        TranslationCore.isPromptEcho(it) ||
                            TranslationCore.isDegenerateRepetition(it)
                    }
                    .orEmpty()
            }
            require(rawTranslated.isNotEmpty()) { "El motor devolvió una traducción vacía." }
            // Barrera de seguridad previa a la validación: quita etiquetas de
            // plantilla filtradas (<translated_text>, <|im_end|>…) y líneas
            // repetidas. Si tras limpiar no queda nada, se descarta el segmento
            // en vez de mostrar basura en pantalla.
            val cleaned = TranslationCore.sanitizeTranslation(rawTranslated)
            require(cleaned.isNotEmpty()) { "El motor devolvió una traducción vacía." }
            val translated = TranslationCore.keepLeadingDashes(
                input.text,
                TranslationCore.tidySpanish(TermEnforcer.enforce(cleaned, input.text, glossary)),
            )

            val validation = TranslationCore.validate(input.text, translated, glossary, properNouns)
            val review = if (input.requestReview) {
                try {
                    val reviewPrompt = buildReviewPrompt(effectiveInput, translated, validation)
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
