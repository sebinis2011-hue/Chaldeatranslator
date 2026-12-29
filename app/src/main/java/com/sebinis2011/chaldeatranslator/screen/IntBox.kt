package com.sebinis2011.chaldeatranslator.screen

/**
 * Plain integer box in screen coordinates (right and bottom exclusive).
 *
 * Pure Kotlin on purpose: it keeps overlay geometry logic runnable in JVM
 * unit tests without Android graphics classes.
 */
data class IntBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2

    init {
        require(right > left && bottom > top) {
            "IntBox must have positive width and height."
        }
    }

    fun containsPoint(x: Int, y: Int): Boolean =
        x in left until right && y in top until bottom
}
