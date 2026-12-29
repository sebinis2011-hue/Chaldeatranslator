package com.sebinis2011.chaldeatranslator.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlaySizingTest {
    @Test fun widensPatchForLongSpanishText() {
        val placed = OverlaySizing.place(100, 1500, 300, 80, 1080, 2400, 120)
        assertTrue(placed.width >= 300)
        assertTrue(placed.left >= 0)
        assertTrue(placed.left + placed.width <= 1080)
    }

    @Test fun heightIsCappedAtTwoPointFourTimes() {
        val placed = OverlaySizing.place(100, 1500, 300, 80, 1080, 2400, 2000)
        assertTrue(placed.height <= (80 * 2.4f).toInt())
    }

    @Test fun neverExceedsScreenBottom() {
        val placed = OverlaySizing.place(100, 2350, 300, 40, 1080, 2400, 200)
        assertTrue(placed.top + placed.height <= 2400)
    }

    @Test fun shortTextKeepsOriginalHeight() {
        val placed = OverlaySizing.place(100, 1500, 300, 80, 1080, 2400, 5)
        assertEquals(80, placed.height)
    }
}
