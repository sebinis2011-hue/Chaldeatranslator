package com.sebinis2011.chaldeatranslator.screen

/**
 * Pure geometry for replacing a detected source line with its Spanish text.
 * Width and height grow with translated text while preserving the OCR source
 * rectangle whenever it fits on the display.
 */
object OverlayLayoutSolver {
    data class Parameters(
        val screenW: Int,
        val screenH: Int,
        val densityScale: Double,
    )

    data class Result(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    )

    fun compute(source: IntBox, textLength: Int, params: Parameters): Result {
        require(params.screenW > 0 && params.screenH > 0) {
            "Screen size must be positive."
        }
        require(textLength >= 0) { "Text length cannot be negative." }

        val left = source.left.coerceIn(0, params.screenW - 1)
        val top = source.top.coerceIn(0, params.screenH - 1)
        val availableWidth = (params.screenW - left).coerceAtLeast(1)
        val sourceWidth = source.width.coerceAtLeast(1).coerceAtMost(availableWidth)
        val preferredMaxWidth = maxOf(dp(MAX_WIDTH_DP, params), sourceWidth)
        val maxWidth = minOf(preferredMaxWidth, availableWidth).coerceAtLeast(sourceWidth)
        val minWidth = minOf(dp(MIN_WIDTH_DP, params), maxWidth)
        val widthGrowth = dp(BASE_WIDTH_GROWTH_DP, params) +
            dp(textLength / CHARS_PER_WIDTH_STEP, params)
        val width = (sourceWidth + widthGrowth).coerceAtMost(maxWidth).coerceAtLeast(minWidth)

        val availableHeight = (params.screenH - top).coerceAtLeast(1)
        val sourceHeight = source.height.coerceAtLeast(1).coerceAtMost(availableHeight)
        val horizontalTextSpace = (width - dp(HORIZONTAL_PADDING_DP, params)).coerceAtLeast(1)
        val estimatedCharsPerLine = (horizontalTextSpace / dp(AVERAGE_CHAR_WIDTH_DP, params))
            .coerceAtLeast(1)
        val estimatedLines = ((textLength.coerceAtLeast(1) + estimatedCharsPerLine - 1) /
            estimatedCharsPerLine).coerceAtLeast(1)
        val estimatedTextHeight = estimatedLines * dp(LINE_HEIGHT_DP, params) +
            dp(VERTICAL_PADDING_DP * 2, params)
        val minimumHeight = sourceHeight + dp(SOURCE_HEIGHT_PADDING_DP, params)
        val height = maxOf(sourceHeight, minimumHeight, estimatedTextHeight)
            .coerceAtMost(availableHeight)

        return Result(left = left, top = top, width = width, height = height)
    }

    private fun dp(value: Int, params: Parameters): Int =
        (value * params.densityScale).toInt()

    private const val MAX_WIDTH_DP = 360
    private const val MIN_WIDTH_DP = 150
    private const val BASE_WIDTH_GROWTH_DP = 56
    private const val CHARS_PER_WIDTH_STEP = 12
    private const val HORIZONTAL_PADDING_DP = 12
    private const val AVERAGE_CHAR_WIDTH_DP = 7
    private const val LINE_HEIGHT_DP = 18
    private const val VERTICAL_PADDING_DP = 4
    private const val SOURCE_HEIGHT_PADDING_DP = 20
}
