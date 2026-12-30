package com.sebinis2011.chaldeatranslator.overlay

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GhostCompensationTest {
    private val panel = 0xFF283C64.toInt()
    private val glyph = 0xFF96DCF0.toInt()

    private fun blend(top: Int, under: Int, alpha: Float, shift: Int) =
        alpha * ((top ushr shift) and 0xFF) + (1 - alpha) * ((under ushr shift) and 0xFF)

    @Test
    fun japaneseGlyphDisappearsAfterSystemBlending() {
        val painted = GhostCompensation.pixel(panel, glyph, 0.8f)
        for (shift in listOf(16, 8, 0)) {
            assertTrue(abs(blend(painted, glyph, 0.8f, shift) - ((panel ushr shift) and 0xFF)) <= 1f)
        }
    }

    @Test
    fun opaqueOverlayIsUnchanged() {
        assertEquals(panel, GhostCompensation.pixel(panel, glyph, 1f))
    }
}
