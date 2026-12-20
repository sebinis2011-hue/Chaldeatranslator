package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion

/** Maps ROI-relative OCR boxes into absolute screen coordinates. */
object ScreenCoordinateMapper {
    fun toScreen(
        regions: List<TextRegion>,
        roiLeft: Int,
        roiTop: Int,
        screenWidth: Int,
        screenHeight: Int,
    ): List<TextRegion> {
        require(roiLeft >= 0 && roiTop >= 0)
        require(screenWidth > roiLeft && screenHeight > roiTop)
        return regions.map { region ->
            val source = region.bounds
            val left = source.left + roiLeft
            val top = source.top + roiTop
            val right = source.right + roiLeft
            val bottom = source.bottom + roiTop
            require(left >= 0 && top >= 0 && right <= screenWidth && bottom <= screenHeight) {
                "OCR bounds extend outside the captured screen."
            }
            TextRegion(
                text = region.text,
                bounds = TextBounds(left, top, right, bottom),
                confidence = region.confidence,
                languageTag = region.languageTag,
            )
        }
    }
}
