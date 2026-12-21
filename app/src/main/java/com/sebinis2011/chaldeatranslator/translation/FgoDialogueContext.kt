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
    private const val MAX_CONTEXT_SEGMENTS = 12
    private const val MAX_CONTEXT_CHARS = 1200

    fun build(segments: List<String>): FgoDialogueContext {
        val normalized = segments.map { it.trim() }.filter { it.isNotEmpty() }
        val joined = buildString {
            normalized.take(MAX_CONTEXT_SEGMENTS).forEachIndexed { index, text ->
                if (length >= MAX_CONTEXT_CHARS) return@forEachIndexed
                val remaining = MAX_CONTEXT_CHARS - length
                append("[${index + 1}] ")
                append(text.take(remaining.coerceAtLeast(0)))
                appendLine()
            }
        }.trim()
        val canonical = normalized.joinToString("\u001f")
        val fingerprint = canonical.hashCode().toUInt().toString(16)
        val prompt = buildString {
            appendLine("CONTEXTO DE ESCENA FATE/GRAND ORDER")
            appendLine("Contexto del mismo diálogo FGO, en orden de lectura. Úsalo para resolver sujetos omitidos, pronombres y tono.")
            appendLine("No inventes datos. Conserva nombres Fate y el orden de los segmentos.")
            appendLine("Fragmentos:")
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
