package com.sebinis2011.chaldeatranslator.ocr

/** Estimates a flat dialogue-panel color from the crop's border ring. */
internal object BackgroundPatchEstimator {
    data class Estimate(val color: Int, val meanAbsoluteDeviation: Int)

    fun estimate(pixels: IntArray, width: Int, height: Int, ring: Int): Estimate? {
        if (width < 3 || height < 3 || pixels.size != width * height) return null
        val thickness = ring.coerceIn(1, minOf(width, height) / 2)
        val border = ArrayList<Int>()
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (x < thickness || x >= width - thickness ||
                    y < thickness || y >= height - thickness
                ) border += pixels[y * width + x]
            }
        }
        if (border.isEmpty()) return null

        fun channelMedian(shift: Int): Int {
            val values = border.map { (it ushr shift) and 0xff }.sorted()
            return values[values.size / 2]
        }

        val alpha = channelMedian(24)
        val red = channelMedian(16)
        val green = channelMedian(8)
        val blue = channelMedian(0)
        val color = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
        val deviation = border.sumOf { pixel ->
            kotlin.math.abs(((pixel ushr 16) and 0xff) - red) +
                kotlin.math.abs(((pixel ushr 8) and 0xff) - green) +
                kotlin.math.abs((pixel and 0xff) - blue)
        } / (border.size * 3)
        return Estimate(color, deviation)
    }
}
