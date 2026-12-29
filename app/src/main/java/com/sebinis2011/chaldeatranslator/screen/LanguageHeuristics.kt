package com.sebinis2011.chaldeatranslator.screen

/**
 * Cheap script counter used to label OCR blocks when the engine runs without
 * a language hint (AUTO mode). It never replaces engine data; it only tags
 * which script dominates a block so counters and routing stay measurable
 * without logging any screen content (issue #13, finding 9).
 */
object LanguageHeuristics {

    const val JAPANESE = "ja"
    const val ENGLISH = "en"

    fun dominantScript(text: String): String? {
        var japanese = 0
        var latin = 0
        for (char in text) when (char) {
            in '\u3040'..'\u30FF' -> japanese++ // hiragana + katakana
            in '\u4E00'..'\u9FFF' -> japanese++ // CJK unified ideographs
            in '\uFF66'..'\uFF9F' -> japanese++ // halfwidth katakana
            in 'a'..'z', in 'A'..'Z' -> latin++
            else -> Unit
        }
        return when {
            japanese == 0 && latin == 0 -> null
            japanese >= latin -> JAPANESE
            else -> ENGLISH
        }
    }
}
