package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenCoordinateMapperTest {
    @Test fun mapsRoiBoundsToScreen() {
        val mapped = ScreenCoordinateMapper.toScreen(
            listOf(TextRegion("こんにちは", TextBounds(10, 20, 110, 50), 0.9f, "ja")),
            40, 900, 480, 1080
        )
        assertEquals(TextBounds(50, 920, 150, 950), mapped.single().bounds)
        assertEquals("こんにちは", mapped.single().text)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBoundsOutsideScreen() {
        ScreenCoordinateMapper.toScreen(
            listOf(TextRegion("x", TextBounds(0, 0, 50, 20))),
            40, 900, 80, 910
        )
    }
}
