package com.sebinis2011.chaldeatranslator.screen

/**
 * Pure geometry for the Spanish translation patch that replaces a detected
 * Japanese/English source line on screen.
 *
 * Spanish text runs noticeably longer than Japanese: the patch grows with the
 * translated length and reserves roughly double the source height so the
 * TextView autosize range (9-14 sp) can fit the text instead of truncating at
 * a fixed five lines. Everything stays inside the screen bounds.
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

        val maxWidth = minOf(dp(360, params), params.screenW - left).coerceAtLeast(1)
        val minWidth = minOf(dp(150, params), maxWidth).coerceAtLeast(1)
        val grow = dp(56, params) + dp(textLength / 12, params)
        val width = (source.width + grow).coerceIn(minWidth, maxWidth)

        val maxHeight = minOf(dp(220, params), params.screenH - top).coerceAtLeast(1)
        val minHeight = minOf(dp(44, params), maxHeight).coerceAtLeast(1)
        val height = (source.height * 2 + dp(20, params)).coerceIn(minHeight, maxHeight)

        return Result(left = left, top = top, width = width, height = height)
    }

    private fun dp(value: Int, params: Parameters): Int =
        (value * params.densityScale).toInt()
}
