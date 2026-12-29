package com.sebinis2011.chaldeatranslator.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayLayoutSolverTest {

    private val params = OverlayLayoutSolver.Parameters(
        screenW = 1080,
        screenH = 1920,
        densityScale = 1.0,
    )

    @Test
    fun shortTextKeepsTheSourceWidth() {
        val result = OverlayLayoutSolver.compute(IntBox(100, 1500, 700, 1540), 20, params)
        assertEquals(600, result.width)
    }

    @Test
    fun patchStopsAtTheNextLineWhenTheTextFits() {
        val result = OverlayLayoutSolver.compute(IntBox(100, 1500, 300, 1540), 400, params, limitBottom = 1550)
        assertEquals(50, result.height)
        assertEquals(980, result.width)
    }

    @Test
    fun veryLongTextGrowsPastTheNextLineInsteadOfBeingCut() {
        val result = OverlayLayoutSolver.compute(IntBox(100, 1500, 300, 1540), 2000, params, limitBottom = 1550)
        assertEquals(125, result.height)
    }

    @Test
    fun placesPatchOverSourceWithSpanishGrowth() {
        val source = IntBox(100, 1500, 300, 1540)
        val result = OverlayLayoutSolver.compute(source, textLength = 48, params = params)
        assertEquals(100, result.left)
        assertEquals(1500, result.top)
        // 48 characters add 48/12 = 4 dp beyond the fixed 56 dp growth:
        // Spanish runs longer than the Japanese source line.
        assertEquals(260, result.width)
        // Two estimated lines plus vertical padding fit without a fixed-height cap.
        assertEquals(48, result.height)
    }

    @Test
    fun longSpanishTextIsCappedByTheMaxWidth() {
        val source = IntBox(100, 1500, 700, 1540)
        val result = OverlayLayoutSolver.compute(source, textLength = 5000, params = params)
        // The patch never gets narrower than the line it has to cover.
        assertEquals(600, result.width)
        assertEquals(420, result.height)
    }

    @Test
    fun patchesNearTheRightEdgeStayOnScreen() {
        val source = IntBox(960, 400, 1080, 440)
        val result = OverlayLayoutSolver.compute(source, textLength = 100, params = params)
        assertEquals(120, result.width)
        assertEquals(1080, result.left + result.width)
    }

    @Test
    fun patchesNearTheBottomStayOnScreen() {
        val source = IntBox(100, 1900, 400, 1920)
        val result = OverlayLayoutSolver.compute(source, textLength = 20, params = params)
        assertEquals(20, result.height)
        assertEquals(1920, result.top + result.height)
    }

    @Test
    fun minimumSizesAreRespected() {
        val source = IntBox(500, 900, 560, 920)
        val result = OverlayLayoutSolver.compute(source, textLength = 0, params = params)
        assertEquals(150, result.width)
        assertEquals(28, result.height)
    }

    @Test
    fun densityScaleGrowsPaddingAndCaps() {
        val scaled = OverlayLayoutSolver.Parameters(
            screenW = 1080,
            screenH = 1920,
            densityScale = 2.0,
        )
        val source = IntBox(100, 1500, 400, 1540)
        val result = OverlayLayoutSolver.compute(source, textLength = 48, params = scaled)
        assertEquals(420, result.width)
        assertEquals(88, result.height)
    }

    @Test
    fun wideSourceBlockIsNeverShrunkBelowItsDetectedWidth() {
        val source = IntBox(100, 500, 900, 560)
        val result = OverlayLayoutSolver.compute(source, textLength = 800, params = params)
        assertTrue(result.width >= source.width)
        assertTrue(result.left + result.width <= params.screenW)
    }

    @Test
    fun longTranslationsCanGrowBeyondTheOldFixedHeightCap() {
        val source = IntBox(100, 300, 700, 340)
        val result = OverlayLayoutSolver.compute(source, textLength = 4000, params = params)
        assertTrue(result.height > 220)
        assertTrue(result.top + result.height <= params.screenH)
    }

    @Test
    fun resultAlwaysStaysInsideTheScreen() {
        val sources = listOf(
            IntBox(0, 0, 500, 100),
            IntBox(900, 1800, 1080, 1920),
            IntBox(400, 900, 700, 960),
        )
        sources.forEach { source ->
            val result = OverlayLayoutSolver.compute(source, textLength = 120, params = params)
            assertTrue(result.left >= 0 && result.top >= 0)
            assertTrue(result.left + result.width <= 1080)
            assertTrue(result.top + result.height <= 1920)
        }
    }
}
