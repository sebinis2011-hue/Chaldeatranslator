package com.sebinis2011.chaldeatranslator.screen

import kotlin.math.abs

/**
 * OCR never reads a screen exactly alike twice: a glyph changes or a box moves
 * a few pixels. A reading that is practically the previous one is replaced by
 * it, so the shown translation is not torn down and redone.
 */
class ReadingStabilizer(private val maxDriftPx: Int = 24) {
    data class Reading(val text: String, val box: IntBox)

    private var previous: List<Reading> = emptyList()

    fun stabilize(current: List<Reading>): List<Reading> {
        val stable = current.map { reading -> previous.firstOrNull { same(it, reading) } ?: reading }
        // One empty pass must not forget what was on screen.
        if (stable.isNotEmpty()) previous = stable
        return stable
    }

    fun reset() {
        previous = emptyList()
    }

    private fun same(a: Reading, b: Reading): Boolean =
        abs(a.box.left + a.box.right - b.box.left - b.box.right) <= maxDriftPx * 2 &&
            abs(a.box.top + a.box.bottom - b.box.top - b.box.bottom) <= maxDriftPx * 2 &&
            similar(a.text.filterNot(Char::isWhitespace), b.text.filterNot(Char::isWhitespace))

    /** One wrong glyph in ten; short lines must match exactly. */
    private fun similar(a: String, b: String): Boolean {
        if (a == b) return true
        val length = maxOf(a.length, b.length)
        if (length < 6 || abs(a.length - b.length) > 2) return false
        return distance(a, b) <= maxOf(1, length / 10)
    }

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) {
                val substitution = row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                next[j] = minOf(substitution, row[j] + 1, next[j - 1] + 1)
            }
            row = next
        }
        return row[b.length]
    }
}
