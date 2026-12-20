package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import org.junit.Assert.assertEquals
import org.junit.Test

class GameTextLayoutTest {
    @Test fun classifiesFgoUiAndLocation() {
        val ui = TextRegion("MENU", TextBounds(1400, 630, 1500, 670))
        val place = TextRegion("ウルク市街", TextBounds(500, 300, 680, 340))
        val groups = GameTextLayout.group(OcrResult(1608, 720, listOf(ui, place), "test"))
            .associateBy { it.kind }
        assertEquals(listOf(ui), groups[GameTextKind.UI]?.regions)
        assertEquals(listOf(place), groups[GameTextKind.LOCATION]?.regions)
    }

    @Test fun preservesUncertainText() {
        val text = TextRegion("謎の文字列", TextBounds(300, 250, 500, 290))
        val groups = GameTextLayout.group(OcrResult(1608, 720, listOf(text), "test"))
        assertEquals(GameTextKind.OTHER, groups.single().kind)
        assertEquals(text, groups.single().regions.single())
    }

    @Test fun doesNotDiscardSingleJapaneseGlyphAsLatinNoise() {
        val glyph = TextRegion("漢", TextBounds(700, 590, 724, 630))
        val groups = GameTextLayout.group(OcrResult(1608, 720, listOf(glyph), "test"))
        assertEquals(glyph, groups.flatMap { it.regions }.single())
    }

    @Test fun preservesSpeakerNameAndRecognizesShortDialogue() {
        val speaker = TextRegion("マーリン", TextBounds(80, 240, 180, 280))
        val shortDialogue = TextRegion("はい", TextBounds(200, 590, 270, 630))
        val result = OcrResult(1608, 720, listOf(speaker, shortDialogue), "test")

        val groups = GameTextLayout.group(result).associateBy { it.kind }

        assertEquals(listOf(speaker), groups[GameTextKind.SPEAKER]?.regions)
        assertEquals(listOf(shortDialogue), groups[GameTextKind.DIALOGUE]?.regions)
    }

    @Test fun doesNotDiscardDialogueJustBecauseItMentionsUruk() {
        val dialogue = TextRegion("ウルクを守るために戦いましょう", TextBounds(180, 570, 900, 630))
        assertEquals(
            GameTextKind.DIALOGUE,
            GameTextLayout.classify(dialogue, 1608, 720)
        )
    }

    @Test fun recognizesLowerScreenDialogue() {
        val dialogue = TextRegion("ここから先へ進みましょう", TextBounds(200, 570, 900, 630))
        assertEquals(
            GameTextKind.DIALOGUE,
            GameTextLayout.group(OcrResult(1608, 720, listOf(dialogue), "test")).single().kind
        )
    }
}
