package com.sebinis2011.chaldeatranslator

/**
 * Parses the output of a batched translation whose segments were marked with
 * ASCII labels of the form [[OCR_NNN]] (up to four digits, zero padded).
 *
 * The inference model is instructed to echo one label per line followed by
 * the translation; code fences and stray prose around the batch must be
 * tolerated. Lines after a label belong to that segment because models
 * occasionally wrap long translations. A label repeated later overwrites the
 * earlier value, mirroring how a model sometimes re-emits a corrected segment.
 *
 * Malformed labels (truncated brackets, mixed case, missing separator, ...)
 * are never glued into the previous segment: a line that opens an OCR label
 * closes the current segment, and when the full grammar does not match, its
 * text is dropped so the affected block falls back to its own translation
 * instead of showing another block's text (issue #13, finding 6).
 *
 * Kept as a pure top-level function so JVM unit tests can cover it directly.
 */
internal fun parseMarkedTranslations(output: String): Map<Int, String> {
    val marker = Regex("""^\s*\[\[\s*OCR[_\-\s]?(\d{1,4})\s*]]\s*(.*)$""", RegexOption.IGNORE_CASE)
    val markerLike = Regex("""^\s*\[\[\s*OCR""", RegexOption.IGNORE_CASE)
    val parsed = linkedMapOf<Int, String>()
    var currentId: Int? = null
    val currentText = StringBuilder()

    fun flush() {
        val id = currentId ?: return
        val value = currentText.toString().trim()
        if (value.isNotBlank()) parsed[id] = value
        currentId = null
        currentText.setLength(0)
    }

    output.lineSequence().forEach { rawLine ->
        val line = rawLine.trim().removePrefix("```").removeSuffix("```").trim()
        val match = marker.matchEntire(line)
        if (match != null) {
            flush()
            currentId = match.groupValues[1].toIntOrNull()
            currentText.append(match.groupValues[2])
        } else if (markerLike.containsMatchIn(line)) {
            // A line that starts like a label but does not follow the grammar
            // cannot be attributed to a segment: close the current one and
            // discard the line instead of appending it to the previous value.
            flush()
        } else if (currentId != null && line.isNotBlank()) {
            if (currentText.isNotEmpty()) currentText.append(' ')
            currentText.append(line)
        }
    }
    flush()
    return parsed
}
