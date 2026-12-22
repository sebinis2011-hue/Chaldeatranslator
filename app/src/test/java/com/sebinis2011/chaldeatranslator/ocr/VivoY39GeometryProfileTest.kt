package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Geometry profile for the Vivo Y39 5G (model V2436).
 *
 * Specs: 6.7" display, 720 x 1608 px, ~264 ppi (about 280 logical dpi under
 * Funtouch 15 / Android 15). The floating translator captures the whole display
 * and only OCRs a lower region of interest (ROI) before mapping the OCR boxes
 * back to absolute screen pixels. These tests pin that arithmetic for the real
 * resolution so a regression is caught without a physical device.
 */
class VivoY39GeometryProfileTest {

    private val screenWidth = 720
    private val screenHeight = 1608
    private val roiTopRatio = 0.35f

    // Mirrors FloatingTranslatorService.onImageAvailable for this display.
    private val roiLeft = screenWidth / 10
    private val roiTop = (screenHeight * roiTopRatio).toInt().coerceIn(0, screenHeight - 1)
    private val roiWidth = (screenWidth - roiLeft * 2).coerceAtLeast(1)
    private val roiHeight = (screenHeight - roiTop).coerceAtLeast(1)

    @Test fun roiArithmeticMatchesTheServiceForTheVivoResolution() {
        assertEquals(72, roiLeft)
        assertEquals(562, roiTop)
        assertEquals(576, roiWidth)
        assertEquals(1046, roiHeight)
        // The ROI must always stay inside the captured display.
        assertTrue(roiLeft + roiWidth <= screenWidth)
        assertTrue(roiTop + roiHeight <= screenHeight)
    }

    @Test fun mapsRoiDialogueBoundsToTheVivoScreen() {
        val mapped = ScreenCoordinateMapper.toScreen(
            listOf(TextRegion("こんにちは", TextBounds(30, 700, 500, 760), 0.9f, "ja")),
            roiLeft, roiTop, screenWidth, screenHeight,
        )
        assertEquals(TextBounds(102, 1262, 572, 1322), mapped.single().bounds)
        assertEquals("こんにちは", mapped.single().text)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRoiBoundsThatOverflowTheVivoScreen() {
        // 0 + 72 still fits, but 700 + 72 = 772 overflows the 720 px width.
        ScreenCoordinateMapper.toScreen(
            listOf(TextRegion("x", TextBounds(0, 0, 700, 50))),
            roiLeft, roiTop, screenWidth, screenHeight,
        )
    }

    @Test fun reproducesTheJapaneseDialogueBoxInsideTheVivoScreen() {
        // Two OCR fragments of one Japanese line plus a second line, all in
        // ROI-relative coordinates as PaddleOCR returns them for 720x1608.
        val fragments = listOf(
            TextRegion("ここから", TextBounds(40, 640, 140, 690), 0.9f, "ja"),
            TextRegion("先へ進むのですね", TextBounds(150, 640, 470, 690), 0.9f, "ja"),
            TextRegion("足元に気をつけて", TextBounds(40, 720, 400, 770), 0.9f, "ja"),
        )

        // extractScreenBlocks: keep every non-UI region, then assemble the box.
        val candidates = fragments.filter {
            it.text.trim().isNotEmpty() &&
                GameTextLayout.classify(it, roiWidth, roiHeight) != GameTextKind.UI
        }
        val blocks = DialogueBlockAssembler.assemble(candidates, roiWidth, roiHeight)
        assertEquals(1, blocks.size)
        assertEquals("ここから先へ進むのですね\n足元に気をつけて", blocks.single().region.text)
        assertEquals(3, blocks.single().sourceRegions)

        val mapped = ScreenCoordinateMapper.toScreen(
            blocks.map { it.region }, roiLeft, roiTop, screenWidth, screenHeight,
        ).single()
        assertEquals(TextBounds(112, 1202, 542, 1332), mapped.bounds)
        assertTrue(mapped.bounds.left >= 0 && mapped.bounds.top >= 0)
        assertTrue(mapped.bounds.right <= screenWidth && mapped.bounds.bottom <= screenHeight)
    }
}
