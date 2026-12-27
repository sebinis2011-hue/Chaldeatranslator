package com.sebinis2011.chaldeatranslator.screen

/**
 * Stable identity for one visible OCR block.
 *
 * Text alone is not a safe overlay key: the same line can appear twice, and a
 * scene can move an unchanged line to a new position. Coarse position buckets
 * tolerate tiny OCR jitter without letting identical lines overwrite each
 * other's TextViews or leaving Japanese text uncovered.
 */
data class OverlayBlockKey(
    val normalizedText: String,
    val xBucket: Int,
    val yBucket: Int,
)

object OverlayBlockIdentity {
    const val DEFAULT_BUCKET_PX = 16

    fun key(
        text: String,
        bounds: IntBox,
        bucketPx: Int = DEFAULT_BUCKET_PX,
    ): OverlayBlockKey {
        require(bucketPx > 0) { "Position bucket must be positive." }
        val centerX = bounds.left + (bounds.right - bounds.left) / 2
        val centerY = bounds.top + (bounds.bottom - bounds.top) / 2
        return OverlayBlockKey(
            normalizedText = text.filterNot(Char::isWhitespace),
            xBucket = Math.floorDiv(centerX, bucketPx),
            yBucket = Math.floorDiv(centerY, bucketPx),
        )
    }
}
