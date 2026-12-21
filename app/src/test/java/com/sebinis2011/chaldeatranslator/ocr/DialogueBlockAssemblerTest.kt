package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogueBlockAssemblerTest {
    @Test fun joinsFragmentsAndAdjacentDialogueLines() {
        val regions = listOf(
            TextRegion("世界", TextBounds(20, 20, 70, 48), 0.9f),
            TextRegion("よ", TextBounds(74, 21, 92, 48), 0.8f),
            TextRegion("こんにちは", TextBounds(20, 55, 130, 84), 0.95f),
        )
        val blocks = DialogueBlockAssembler.assemble(regions, 300, 200)
        assertEquals(1, blocks.size)
        assertEquals("世界よ\nこんにちは", blocks.single().region.text)
        assertEquals(3, blocks.single().sourceRegions)
        assertEquals(TextBounds(20, 20, 130, 84), blocks.single().region.bounds)
    }

    @Test fun joinsDetachedJapaneseLeadGlyphAndDashIntoFullDialogueBounds() {
        val regions = listOf(
            TextRegion("――", TextBounds(10, 20, 60, 50)),
            TextRegion("人", TextBounds(65, 23, 90, 49)),
            TextRegion("を羨んだコトはあるか？", TextBounds(95, 30, 360, 65)),
        )
        val block = DialogueBlockAssembler.assemble(regions, 640, 360).single()
        assertEquals("――人を羨んだコトはあるか？", block.region.text)
        assertEquals(TextBounds(10, 20, 360, 65), block.region.bounds)
        assertEquals(3, block.sourceRegions)
    }

    @Test fun leavesDistantTextAsSeparateBlocks() {
        val regions = listOf(
            TextRegion("ウルク", TextBounds(10, 10, 80, 38)),
            TextRegion("こんにちは世界です", TextBounds(20, 150, 220, 184)),
        )
        assertEquals(2, DialogueBlockAssembler.assemble(regions, 300, 220).size)
    }

    @Test fun readsVerticalJapaneseColumnsTopToBottomAndRightToLeft() {
        val regions = listOf(
            TextRegion("左列", TextBounds(60, 10, 84, 100), 0.9f, "ja"),
            TextRegion("右列", TextBounds(100, 10, 124, 100), 0.95f, "ja"),
        )
        val blocks = DialogueBlockAssembler.assemble(regions, 240, 180)
        assertEquals(1, blocks.size)
        assertEquals("右列左列", blocks.single().region.text)
        assertEquals(2, blocks.single().sourceRegions)
        assertEquals(TextBounds(60, 10, 124, 100), blocks.single().region.bounds)
    }

    @Test fun ordersFragmentsWithinVerticalColumnsFromTopToBottom() {
        val regions = listOf(
            TextRegion("下", TextBounds(100, 55, 124, 95), 0.9f, "ja"),
            TextRegion("上", TextBounds(100, 10, 124, 50), 0.9f, "ja"),
            TextRegion("左", TextBounds(60, 10, 84, 95), 0.9f, "ja"),
        )
        val block = DialogueBlockAssembler.assemble(regions, 240, 180).single()
        assertEquals("上下左", block.region.text)
    }

    @Test fun keepsSeparateVerticalBlocksInRightToLeftOrder() {
        val regions = listOf(
            TextRegion("左列", TextBounds(20, 10, 40, 75), 0.9f, "ja"),
            TextRegion("右列", TextBounds(140, 10, 160, 75), 0.9f, "ja"),
        )
        val blocks = DialogueBlockAssembler.assemble(regions, 240, 180)
        assertEquals(2, blocks.size)
        assertEquals("右列", blocks[0].region.text)
        assertEquals("左列", blocks[1].region.text)
    }

    @Test fun ignoresBlankRegions() {
        assertTrue(DialogueBlockAssembler.assemble(
            listOf(TextRegion("  ", TextBounds(1, 1, 5, 8))), 100, 100
        ).isEmpty())
    }
}
