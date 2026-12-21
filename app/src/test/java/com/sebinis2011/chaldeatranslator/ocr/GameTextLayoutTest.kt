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

    @Test fun filtersFgoRightRailControls() {
        val auto = TextRegion("AUTO", TextBounds(620, 300, 638, 320))
        val groups = GameTextLayout.group(OcrResult(640, 359, listOf(auto), "test"))
        assertEquals(GameTextKind.UI, groups.single().kind)
    }

    @Test fun filtersTinySingleGlyphFuriganaNoise() {
        val glyph = TextRegion("指", TextBounds(180, 270, 188, 282))
        val groups = GameTextLayout.group(OcrResult(640, 359, listOf(glyph), "test"))
        assertEquals(GameTextKind.UI, groups.single().kind)
    }

    @Test fun keepsFullSizeSingleJapaneseDialogueGlyph() {
        val glyph = TextRegion("あ", TextBounds(120, 280, 145, 310))
        val groups = GameTextLayout.group(OcrResult(640, 359, listOf(glyph), "test"))
        assertEquals(glyph, groups.flatMap { it.regions }.single())
    }

    @Test fun keepsTinyJapaneseGlyphWhenItBelongsToDialogueLine() {
        val glyph = TextRegion("人", TextBounds(180, 296, 188, 308))
        val phrase = TextRegion("を羨んだコトはあるか？", TextBounds(190, 290, 500, 322))
        assertEquals(
            true,
            GameTextLayout.isInlineDialogueFragment(
                glyph, listOf(glyph, phrase), 640, 360
            )
        )
    }

    @Test fun doesNotKeepTinyJapaneseGlyphFarFromDialogue() {
        val glyph = TextRegion("人", TextBounds(180, 100, 188, 112))
        val phrase = TextRegion("を羨んだコトはあるか？", TextBounds(300, 290, 500, 322))
        assertEquals(
            false,
            GameTextLayout.isInlineDialogueFragment(
                glyph, listOf(glyph, phrase), 640, 360
            )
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
