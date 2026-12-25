package com.sebinis2011.chaldeatranslator.screen

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingOrderSorterTest {

    private data class Block(val box: IntBox, val tag: String)

    private fun sort(blocks: List<Block>) = ReadingOrderSorter.sort(blocks) { it.box }

    @Test
    fun horizontalRowsReadTopToBottomLeftToRight() {
        val blocks = listOf(
            Block(IntBox(600, 100, 900, 140), "row1-right"),
            Block(IntBox(100, 100, 400, 140), "row1-left"),
            Block(IntBox(600, 200, 900, 240), "row2-right"),
            Block(IntBox(100, 200, 400, 240), "row2-left"),
        )
        val order = sort(blocks).map { it.tag }
        assertEquals(listOf("row1-left", "row1-right", "row2-left", "row2-right"), order)
    }

    @Test
    fun verticalColumnsReadRightToLeft() {
        val blocks = listOf(
            Block(IntBox(100, 100, 140, 400), "column-left"),
            Block(IntBox(300, 100, 340, 400), "column-middle"),
            Block(IntBox(500, 100, 540, 400), "column-right"),
        )
        val order = sort(blocks).map { it.tag }
        assertEquals(listOf("column-right", "column-middle", "column-left"), order)
    }

    @Test
    fun mixedLayoutReadsVerticalColumnsBeforeHorizontalRows() {
        val blocks = listOf(
            Block(IntBox(100, 300, 500, 340), "dialogue-line"),
            Block(IntBox(700, 100, 740, 400), "vertical-name"),
            Block(IntBox(800, 100, 840, 400), "vertical-title"),
        )
        val order = sort(blocks).map { it.tag }
        assertEquals(listOf("vertical-title", "vertical-name", "dialogue-line"), order)
    }

    @Test
    fun slightlyMisalignedLinesStillShareARow() {
        val blocks = listOf(
            Block(IntBox(100, 200, 400, 260), "a"),
            Block(IntBox(500, 225, 800, 285), "b"),
            Block(IntBox(900, 380, 1200, 440), "c"),
        )
        val order = sort(blocks).map { it.tag }
        assertEquals(listOf("a", "b", "c"), order)
    }

    @Test
    fun singleVerticalRunFallsBackToRows() {
        val blocks = listOf(
            Block(IntBox(100, 100, 400, 140), "dialogue"),
            Block(IntBox(700, 100, 740, 400), "vertical-name"),
        )
        val order = sort(blocks).map { it.tag }
        assertEquals(listOf("dialogue", "vertical-name"), order)
    }

    @Test
    fun emptyAndSingletonInputsAreStable() {
        assertEquals(0, sort(emptyList()).size)
        val single = listOf(Block(IntBox(0, 0, 10, 10), "only"))
        assertEquals(listOf("only"), sort(single).map { it.tag })
    }
}
