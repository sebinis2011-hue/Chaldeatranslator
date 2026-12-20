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

    @Test fun leavesDistantTextAsSeparateBlocks() {
        val regions = listOf(
            TextRegion("ウルク", TextBounds(10, 10, 80, 38)),
            TextRegion("こんにちは世界です", TextBounds(20, 150, 220, 184)),
        )
        assertEquals(2, DialogueBlockAssembler.assemble(regions, 300, 220).size)
    }

    @Test fun ignoresBlankRegions() {
        assertTrue(DialogueBlockAssembler.assemble(
            listOf(TextRegion("  ", TextBounds(1, 1, 5, 8))), 100, 100
        ).isEmpty())
    }
}
