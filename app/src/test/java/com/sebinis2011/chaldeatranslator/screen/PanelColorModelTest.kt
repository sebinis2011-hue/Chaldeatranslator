package com.sebinis2011.chaldeatranslator.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelColorModelTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun gradientImage(w: Int, h: Int): IntArray =
        IntArray(w * h) { i ->
            val y = i / w
            val v = 40 + y * 2
            rgb(v, v, v + 20)
        }

    @Test
    fun readsTopAndBottomOfVerticalGradient() {
        val w = 100
        val h = 60
        val img = gradientImage(w, h)
        // "text" box rows 20..40: paint white ink inside it.
        for (y in 20 until 40) for (x in 10 until 90) img[y * w + x] = rgb(255, 255, 255)
        val model = PanelColorModel.estimate(img, w, h, 10, 20, 90, 40, fallback = 0)
        val topExpected = 40 + 19 * 2
        val bottomExpected = 40 + 40 * 2
        assertTrue(kotlin.math.abs(((model.top shr 16) and 0xFF) - topExpected) <= 6)
        assertTrue(kotlin.math.abs(((model.bottom shr 16) and 0xFF) - bottomExpected) <= 8)
        assertTrue(((model.bottom shr 16) and 0xFF) > ((model.top shr 16) and 0xFF))
    }

    @Test
    fun medianIgnoresOutlierPixelsInStrip() {
        val w = 50
        val h = 40
        val img = IntArray(w * h) { rgb(30, 40, 60) }
        // a few bright outline pixels in the strip above the box
        for (x in 12 until 16) img[18 * w + x] = rgb(255, 255, 255)
        val model = PanelColorModel.estimate(img, w, h, 10, 20, 40, 30, fallback = 0)
        assertEquals(rgb(30, 40, 60), model.top)
        assertEquals(rgb(30, 40, 60), model.bottom)
    }

    @Test
    fun usesOppositeStripWhenBoxTouchesImageEdge() {
        val w = 40
        val h = 30
        val img = IntArray(w * h) { rgb(10, 20, 30) }
        val model = PanelColorModel.estimate(img, w, h, 5, 0, 35, 12, fallback = rgb(1, 2, 3))
        assertEquals(rgb(10, 20, 30), model.top)
        assertEquals(rgb(10, 20, 30), model.bottom)
    }

    @Test
    fun fallsBackWhenNothingReadable() {
        val fb = rgb(27, 36, 50)
        val model = PanelColorModel.estimate(IntArray(0), 0, 0, 0, 0, 0, 0, fb)
        assertEquals(fb, model.top)
        assertEquals(fb, model.bottom)
    }

    @Test
    fun averageIsMidpoint() {
        assertEquals(rgb(20, 30, 40), PanelColorModel(rgb(10, 20, 30), rgb(30, 40, 50)).average)
    }
}
