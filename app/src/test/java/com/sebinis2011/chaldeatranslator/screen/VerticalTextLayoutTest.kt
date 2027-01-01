package com.sebinis2011.chaldeatranslator.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerticalTextLayoutTest {
    private val column = IntBox(1000, 100, 1040, 500)

    @Test fun letterSizeComesFromTheColumnWidthNotItsHeight() {
        assertTrue(VerticalTextLayout.isVertical(column, "縦書きの文章です次へ"))
        assertEquals(30f, VerticalTextLayout.glyphSize(column, "縦書きの文章です次へ"), 0.5f)
    }

    @Test fun horizontalLinesAreNotVertical() {
        assertFalse(VerticalTextLayout.isVertical(IntBox(0, 0, 400, 40), "横書きの文章"))
        assertFalse(VerticalTextLayout.isVertical(column, "AUTO"))
    }

    @Test fun aColumnAtTheRightEdgeGrowsLeftwards() {
        val width = VerticalTextLayout.width(column, 900, 1080)
        assertEquals(900, width)
        assertEquals(140, VerticalTextLayout.left(column, width, 1080))
        assertEquals(486, VerticalTextLayout.width(column, 50, 1080))
    }
}
