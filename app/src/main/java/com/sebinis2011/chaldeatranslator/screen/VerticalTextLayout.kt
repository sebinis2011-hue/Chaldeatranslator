package com.sebinis2011.chaldeatranslator.screen

import kotlin.math.sqrt

/**
 * Placement of a Spanish (horizontal) translation over vertical Japanese
 * columns. A column's height says nothing about its letter size, and a narrow
 * column is no place for a horizontal sentence.
 */
object VerticalTextLayout {
    private const val VERTICAL_ASPECT = 1.5f
    private const val GLYPH_FRACTION = 0.75f
    private const val MIN_WIDTH_FRACTION = 0.45f

    fun isVertical(box: IntBox, text: String): Boolean =
        box.height >= box.width * VERTICAL_ASPECT &&
            '\n' !in text &&
            text.count { it in '\u3040'..'\u30ff' || it in '\u3400'..'\u9fff' } >= 2

    /** Each Japanese character fills about one square of the block. */
    fun glyphSize(box: IntBox, text: String): Float {
        val characters = text.count { !it.isWhitespace() }.coerceAtLeast(1)
        val side = sqrt(box.width.toFloat() * box.height / characters)
        return minOf(side, box.width.toFloat()) * GLYPH_FRACTION
    }

    /** Wide enough to read, never wider than the screen. */
    fun width(box: IntBox, wanted: Int, screenWidth: Int): Int {
        val minimum = maxOf(box.width, (screenWidth * MIN_WIDTH_FRACTION).toInt())
        val maximum = maxOf(minimum, screenWidth * 9 / 10)
        return wanted.coerceIn(minimum, maximum)
    }

    /** Grows leftwards from the rightmost column, where tategaki starts. */
    fun left(box: IntBox, width: Int, screenWidth: Int): Int =
        (box.right - width).coerceIn(0, maxOf(0, screenWidth - width))
}
