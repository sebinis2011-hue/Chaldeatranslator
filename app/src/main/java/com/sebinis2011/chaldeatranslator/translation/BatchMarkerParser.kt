package com.sebinis2011.chaldeatranslator.translation

/**
 * Hardened parser for the [[OCR_NNN]] batch-translation marker format.
 *
 * Guarantees required by issue #13 (finding 6):
 * - A returned id is never mapped to another block's text.
 * - Ids outside the requested batch are dropped, never surfaced.
 * - A duplicated id is dropped entirely so the caller falls back to a
 *   per-block translation instead of guessing which occurrence is right.
 * - Any malformed marker line (a line that looks like a marker but does not
 *   match the exact format) invalidates the whole batch parse: silently
 *   appending its text to the previous segment would mis-map translations.
 *
 * Missing ids are simply absent from [Result.translations]; the caller
 * already falls back to individual translation for absent ids.
 */
object BatchMarkerParser {

    private val MARKER = Regex("""^\s*\[\[OCR_(\d{3})]]\s*(.*)$""")
    private val MALFORMED_MARKER_HINT = Regex("""\[\[\s*OCR""")

    data class Result(
        val translations: Map<Int, String>,
        val malformedMarkerFound: Boolean,
        val duplicateIds: Set<Int>,
        val outOfBatchIds: Set<Int>,
    ) {
        /** True when the batch parse contains no structural anomaly. */
        val isTrustworthy: Boolean
            get() = !malformedMarkerFound && duplicateIds.isEmpty()
    }

    fun parse(output: String, expectedIds: Set<Int>): Result {
        val translations = linkedMapOf<Int, String>()
        val duplicates = linkedSetOf<Int>()
        val outOfBatch = linkedSetOf<Int>()
        var malformed = false
        var currentId: Int? = null
        val currentText = StringBuilder()

        fun flush() {
            val id = currentId ?: return
            val value = currentText.toString().trim()
            currentId = null
            currentText.setLength(0)
            if (value.isBlank()) return
            if (id !in expectedIds) {
                outOfBatch += id
                return
            }
            if (translations.containsKey(id)) {
                // Ambiguous mapping: drop both occurrences, fall back per block.
                duplicates += id
                translations.remove(id)
                return
            }
            translations[id] = value
        }

        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim().removePrefix("```").removeSuffix("```").trim()
            if (line.isBlank()) {
                return@forEach
            }
            val match = MARKER.matchEntire(line)
            when {
                match != null -> {
                    flush()
                    currentId = match.groupValues[1].toIntOrNull()
                    currentText.append(match.groupValues[2])
                }
                MALFORMED_MARKER_HINT.containsMatchIn(line) -> {
                    // e.g. [[OCR_12]] with two digits, [[OCR 013]], [[OCR013]]:
                    // attaching this line to the previous segment would map one
                    // block's text onto another, so invalidate the batch.
                    flush()
                    malformed = true
                    currentId = null
                }
                currentId != null -> {
                    if (currentText.isNotEmpty()) currentText.append(' ')
                    currentText.append(line)
                }
            }
        }
        flush()
        // A malformed marker means the model's output structure is broken:
        // keeping the segments parsed so far could still mis-map text that
        // belongs to an unrecognized segment, so drop the whole batch and
        // let the caller fall back to per-block translation.
        val finalTranslations = if (malformed) emptyMap() else translations
        return Result(finalTranslations, malformed, duplicates, outOfBatch)
    }
}
