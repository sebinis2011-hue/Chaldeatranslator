package com.sebinis2011.chaldeatranslator.screen

/**
 * Vertical colour model of the panel behind a line of text.
 *
 * FGO dialogue panels are mostly vertical gradients. A single flat colour
 * (the old "mean of 8 ring points") leaves a visible seam between the
 * reconstructed source line and the extra room the longer Spanish text needs.
 * This model keeps the colour just above ([top]) and just below ([bottom]) the
 * text, taking per-channel medians of the two strips so stray outline or glow
 * pixels do not skew it. Pure Kotlin so it can be unit tested on the JVM.
 */
data class PanelColorModel(val top: Int, val bottom: Int) {

    /** Mean of the two ends, used for contrast decisions. */
    val average: Int
        get() = rgb(
            (red(top) + red(bottom)) / 2,
            (green(top) + green(bottom)) / 2,
            (blue(top) + blue(bottom)) / 2,
        )

    companion object {
        /**
         * Estimates the model from ARGB [pixels] (row-major, [width] x [height])
         * around [left],[top],[right],[bottom] (right/bottom exclusive).
         * [fallback] is returned for both ends when no strip can be read.
         */
        fun estimate(
            pixels: IntArray,
            width: Int,
            height: Int,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            fallback: Int,
        ): PanelColorModel {
            if (width <= 0 || height <= 0 || pixels.size < width * height) {
                return PanelColorModel(fallback, fallback)
            }
            val l = left.coerceIn(0, width - 1)
            val r = right.coerceIn(l + 1, width)
            val t = top.coerceIn(0, height)
            val b = bottom.coerceIn(0, height)
            val thickness = ((b - t) / 6).coerceIn(2, 6)

            val above = strip(pixels, width, l, r, (t - thickness).coerceAtLeast(0), t)
            val below = strip(pixels, width, l, r, b.coerceAtMost(height), (b + thickness).coerceAtMost(height))
            val topColor = above ?: below ?: fallback
            val bottomColor = below ?: above ?: fallback
            return PanelColorModel(topColor, bottomColor)
        }

        private fun strip(pixels: IntArray, width: Int, l: Int, r: Int, y0: Int, y1: Int): Int? {
            if (y1 <= y0 || r <= l) return null
            val n = (y1 - y0) * (r - l)
            val reds = IntArray(n)
            val greens = IntArray(n)
            val blues = IntArray(n)
            var i = 0
            for (y in y0 until y1) {
                for (x in l until r) {
                    val c = pixels[y * width + x]
                    reds[i] = red(c); greens[i] = green(c); blues[i] = blue(c)
                    i++
                }
            }
            return rgb(median(reds), median(greens), median(blues))
        }

        private fun median(values: IntArray): Int {
            values.sort()
            return values[values.size / 2]
        }

        private fun red(c: Int) = (c shr 16) and 0xFF
        private fun green(c: Int) = (c shr 8) and 0xFF
        private fun blue(c: Int) = c and 0xFF
        private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
