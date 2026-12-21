package com.sebinis2011.chaldeatranslator.inference

/**
 * Encodes and decodes the JNI generation payload.
 *
 * `chaldea_llama.cpp` returns the generated text, a NUL separator (which can
 * never occur in llama.cpp token pieces) and a metadata line:
 *
 *     <text> \u0000 CHALDEA_META|<STATUS>|<tokensGenerated>
 *
 * This lets Kotlin distinguish a complete generation from one truncated at
 * the token limit or canceled mid-flight (issue #13, findings 3 and 4) while
 * keeping plain-text backward compatibility with older native builds that
 * return the raw text only.
 */
object NativePayloadCodec {

    const val META_PREFIX = "CHALDEA_META|"
    const val META_SEPARATOR = '\u0000'

    enum class GenerationStatus { COMPLETE, TRUNCATED, CANCELED, ERROR, LEGACY }

    data class GenerationResult(
        val text: String,
        val status: GenerationStatus,
        val tokensGenerated: Int? = null,
    ) {
        val isComplete: Boolean get() = status == GenerationStatus.COMPLETE
    }

    fun encode(text: String, status: GenerationStatus, tokensGenerated: Int): String =
        text + META_SEPARATOR + META_PREFIX + status.name + "|" + tokensGenerated

    fun decode(raw: String): GenerationResult {
        val metaIndex = raw.lastIndexOf(META_SEPARATOR)
        if (metaIndex < 0) return GenerationResult(raw, GenerationStatus.LEGACY)
        val text = raw.substring(0, metaIndex)
        val meta = raw.substring(metaIndex + 1)
        if (!meta.startsWith(META_PREFIX)) {
            // NUL present but not our metadata: treat everything as text.
            return GenerationResult(raw, GenerationStatus.LEGACY)
        }
        val parts = meta.removePrefix(META_PREFIX).split('|')
        val status = when (parts.getOrNull(0)) {
            GenerationStatus.COMPLETE.name -> GenerationStatus.COMPLETE
            GenerationStatus.TRUNCATED.name -> GenerationStatus.TRUNCATED
            GenerationStatus.CANCELED.name -> GenerationStatus.CANCELED
            GenerationStatus.ERROR.name -> GenerationStatus.ERROR
            else -> GenerationStatus.ERROR
        }
        val tokens = parts.getOrNull(1)?.toIntOrNull()
        return GenerationResult(text, status, tokens)
    }
}
