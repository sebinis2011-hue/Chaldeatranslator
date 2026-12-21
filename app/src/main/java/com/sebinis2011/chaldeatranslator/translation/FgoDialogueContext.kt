package com.sebinis2011.chaldeatranslator.translation

/**
 * Builds a compact scene context from the OCR blocks that belong to the
 * currently stable FGO frame. It is prompt context only: source blocks and
 * their screen bounds remain unchanged for overlay rendering.
 */
data class FgoDialogueContext(
    val prompt: String,
    val fingerprint: String,
    val segmentCount: Int,
    val isMultiLine: Boolean,
)

object FgoDialogueContextBuilder {
    fun build(segments: List<String>): FgoDialogueContext {
        val normalized = segments.map { it.trim() }.filter { it.isNotEmpty() }
        val joined = normalized.mapIndexed { index, text ->
            "[${index + 1}] $text"
        }.joinToString("\n")
        val canonical = normalized.joinToString("\u001f")
        val fingerprint = canonical.hashCode().toUInt().toString(16)
        val prompt = buildString {
            appendLine("CONTEXTO DE ESCENA FATE/GRAND ORDER")
            appendLine("Los siguientes fragmentos proceden del mismo fotograma estable y están en orden de lectura.")
            appendLine("Úsalos como contexto mutuo para resolver sujetos omitidos, pronombres, continuidad y tono.")
            appendLine("No inventes información que no esté respaldada por los fragmentos.")
            appendLine("Conserva nombres propios y términos Fate según el glosario.")
            appendLine("No mezcles el contenido de los fragmentos ni cambies su orden.")
            appendLine("Fragmentos visibles:")
            append(joined)
        }
        return FgoDialogueContext(
            prompt = prompt,
            fingerprint = fingerprint,
            segmentCount = normalized.size,
            isMultiLine = normalized.size > 1 || normalized.any { '\n' in it },
        )
    }
}

/** Selects prompt strategy without loading extra models or increasing RAM use. */
enum class TranslationRoute { FAST, SCENE_CONTEXT }

object FgoTranslationRouter {
    fun route(source: String, context: FgoDialogueContext): TranslationRoute {
        val complexity = source.count { it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' }
        return if (context.isMultiLine || context.segmentCount > 1 || complexity >= 70) {
            TranslationRoute.SCENE_CONTEXT
        } else {
            TranslationRoute.FAST
        }
    }
}
