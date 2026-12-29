package com.sebinis2011.chaldeatranslator.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlaySizingTest {

    @Test
    fun keepsTheSourceBoxWhenTheTranslationFits() {
        val placement = OverlaySizing.place(
            sourceTop = 800, sourceHeight = 60, lineHeightPx = 30, lineCount = 2, screenHeight = 2000
        )
        assertEquals(800, placement.top)
        assertEquals(60, placement.height)
        assertFalse(placement.truncated)
    }

    @Test
    fun growsOnlyToTheLinesTheTranslationNeeds() {
        // Caja JP de una línea (60 px) y traducción de 3 líneas de 30 px.
        val placement = OverlaySizing.place(
            sourceTop = 800, sourceHeight = 60, lineHeightPx = 30, lineCount = 3, screenHeight = 2000
        )
        assertEquals(90, placement.height)
        assertFalse(placement.truncated)
    }

    @Test
    fun capsGrowthByTheRelativeFactorAndTheLineLimit() {
        // 10 líneas necesarias sobre una caja de 50 px: el tope de 5 líneas y
        // el factor 2.4× (120 px) acotan el resultado en 100 px de líneas.
        val placement = OverlaySizing.place(
            sourceTop = 900, sourceHeight = 50, lineHeightPx = 20, lineCount = 10, screenHeight = 2000
        )
        assertEquals(100, placement.height)
        assertTrue(placement.truncated)
    }

    @Test
    fun neverExceedsTheScreenAndShiftsUpToFit() {
        val placement = OverlaySizing.place(
            sourceTop = 1950, sourceHeight = 100, lineHeightPx = 50, lineCount = 3, screenHeight = 2000
        )
        assertTrue(placement.top + placement.height <= 2000)
        assertEquals(150, placement.height)
        assertEquals(1850, placement.top)
    }

    @Test
    fun singleLineBoxStaysPut() {
        val placement = OverlaySizing.place(
            sourceTop = 1000, sourceHeight = 1, lineHeightPx = 1, lineCount = 1, screenHeight = 2000
        )
        assertEquals(1, placement.height)
        assertFalse(placement.truncated)
    }

    @Test
    fun blockKeySeparatesIdenticalTextAtDifferentPositions() {
        val a = OverlaySizing.blockKey("マシュ", top = 1200, left = 200)
        val b = OverlaySizing.blockKey("マシュ", top = 1400, left = 200)
        assertTrue(a != b)
        // Con jitter de pocos píxeles la clave se mantiene (bucket de 16 px).
        assertEquals(
            OverlaySizing.blockKey("マシュ", top = 1200, left = 200),
            OverlaySizing.blockKey("マシュ", top = 1208, left = 204)
        )
        // Y incluye el texto para no reutilizar la vista con otra línea.
        assertTrue(
            OverlaySizing.blockKey("マシュ", top = 1200, left = 200) !=
                OverlaySizing.blockKey("オルガマリー", top = 1200, left = 200)
        )
    }
}
