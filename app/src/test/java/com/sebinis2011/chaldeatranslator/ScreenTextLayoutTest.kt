package com.sebinis2011.chaldeatranslator

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenTextLayoutTest {
    @Test
    fun horizontalReadingOrderGroupsNearbyFragmentsOnSameLine() {
        val input = listOf(
            FingerprintBlock("右", 180, 20, 220, 50),
            FingerprintBlock("左", 100, 21, 140, 49),
            FingerprintBlock("次", 100, 90, 140, 120),
        )

        val result = orderAndGroupScreenBlocks(input)

        assertEquals(2, result.size)
        assertEquals("左右", result[0].text)
        assertEquals("次", result[1].text)
        assertEquals(100, result[0].left)
        assertEquals(220, result[0].right)
    }

    @Test
    fun distantBlocksOnSameRowAreNotMerged() {
        val input = listOf(
            FingerprintBlock("MENU", 20, 20, 80, 45),
            FingerprintBlock("観測所", 250, 20, 320, 45),
        )

        val result = orderAndGroupScreenBlocks(input)

        assertEquals(listOf("MENU", "観測所"), result.map { it.text })
    }

    @Test
    fun horizontalReadingOrderIsTopToBottomThenLeftToRight() {
        val input = listOf(
            FingerprintBlock("右下", 200, 100, 260, 130),
            FingerprintBlock("左下", 20, 100, 80, 130),
            FingerprintBlock("上", 20, 20, 80, 50),
        )

        val result = orderAndGroupScreenBlocks(input)

        assertEquals(listOf("上", "左下", "右下"), result.map { it.text })
    }

    @Test
    fun verticalReadingOrderUsesRightToLeftColumns() {
        val input = listOf(
            FingerprintBlock("左上", 20, 20, 50, 60),
            FingerprintBlock("右下", 100, 100, 130, 140),
            FingerprintBlock("右上", 100, 20, 130, 60),
            FingerprintBlock("左下", 20, 100, 50, 140),
        )

        val result = orderAndGroupScreenBlocks(input, ScreenReadingDirection.VERTICAL)

        assertEquals(listOf("右上", "右下", "左上", "左下"), result.map { it.text })
    }

    @Test
    fun adjacentLatinFragmentsReceiveASeparator() {
        val input = listOf(
            FingerprintBlock("AP", 10, 10, 35, 30),
            FingerprintBlock("679", 40, 10, 70, 30),
        )

        val result = orderAndGroupScreenBlocks(input)

        assertEquals("AP 679", result.single().text)
    }
}
