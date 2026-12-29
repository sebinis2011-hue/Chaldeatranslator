package com.sebinis2011.chaldeatranslator.ocr

/**
 * Calcula el rectangulo del parche de traduccion a partir de la caja OCR.
 *
 * El espanol ocupa mas que el japones, asi que el parche se ensancha hasta un
 * 78 % de la pantalla y crece en alto hasta 2.4x la caja original (maximo 5
 * lineas), siempre dentro de la pantalla. Logica pura, testeable en JVM.
 */
data class OverlayRect(val left: Int, val top: Int, val width: Int, val height: Int)

object OverlaySizing {
    const val MAX_HEIGHT_FACTOR = 2.4f
    const val MAX_LINES = 5
    private const val MARGIN = 8
    private const val MIN_CHARS_PER_LINE = 8
    private const val CHAR_WIDTH_PX = 14

    fun place(
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        screenWidth: Int,
        screenHeight: Int,
        textLength: Int,
    ): OverlayRect {
        val safeWidth = width.coerceAtLeast(1)
        val safeHeight = height.coerceAtLeast(1)
        val targetWidth = maxOf(safeWidth, (screenWidth * 0.78f).toInt())
            .coerceAtMost((screenWidth - 2 * MARGIN).coerceAtLeast(1))
        val newLeft = left.coerceIn(MARGIN, (screenWidth - targetWidth - MARGIN).coerceAtLeast(MARGIN))
        val charsPerLine = maxOf(MIN_CHARS_PER_LINE, targetWidth / CHAR_WIDTH_PX)
        val lines = ((textLength + charsPerLine - 1) / charsPerLine).coerceIn(1, MAX_LINES)
        val lineHeight = maxOf(18, safeHeight / 2)
        val needed = lines * lineHeight + 8
        val maxHeight = (safeHeight * MAX_HEIGHT_FACTOR).toInt().coerceAtLeast(safeHeight)
        val newHeight = maxOf(safeHeight, minOf(needed, maxHeight))
            .coerceAtMost((screenHeight - top - MARGIN).coerceAtLeast(1))
        return OverlayRect(newLeft, top.coerceAtLeast(0), targetWidth, newHeight)
    }
}
