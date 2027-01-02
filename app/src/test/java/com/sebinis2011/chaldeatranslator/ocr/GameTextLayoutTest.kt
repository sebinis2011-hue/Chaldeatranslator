package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import org.junit.Assert.assertEquals
import org.junit.Test

class GameTextLayoutTest {
    @Test
    fun fullScreenKeepsMenusAndDropsCounters() {
        listOf("サーヴァント強化", "召喚", "Close").forEach { org.junit.Assert.assertTrue(it, GameTextLayout.isScreenText(it)) }
        listOf("AP", "123/140", "Lv. 90", "SKIP▶▶", "・・・").forEach { org.junit.Assert.assertFalse(it, GameTextLayout.isScreenText(it)) }
    }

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

    @Test fun recognizesLowerScreenDialogue() {
        val dialogue = TextRegion("ここから先へ進みましょう", TextBounds(200, 570, 900, 630))
        assertEquals(
            GameTextKind.DIALOGUE,
            GameTextLayout.group(OcrResult(1608, 720, listOf(dialogue), "test")).single().kind
        )
    }

    @Test fun gameButtonsAreNotTranslated() {
        listOf("LOG", "AUTO", "SKIP", "Auto").forEach {
            val button = TextRegion(it, TextBounds(1300, 420, 1400, 460))
            assertEquals(it, GameTextKind.UI, GameTextLayout.classify(button, 1608, 720))
        }
    }

    @Test fun dashRunsFromDecorationsAreNoise() {
        listOf("ーーーーー", "———", "一一").forEach {
            val rule = TextRegion(it, TextBounds(190, 540, 500, 552))
            assertEquals(it, GameTextKind.UI, GameTextLayout.classify(rule, 1608, 720))
        }
    }

    @Test fun skipButtonReadWithItsArrowsIsStillUi() {
        listOf("SKIP", "SKIPY", "SKIP▶▶", "skip >>").forEach { text ->
            val region = dev.chaldea.ocr.TextRegion(text, dev.chaldea.ocr.TextBounds(1300, 20, 1420, 60))
            org.junit.Assert.assertEquals(text, GameTextKind.UI, GameTextLayout.classify(region, 1608, 720))
        }
    }

    @Test fun furiganaAboveALineIsDroppedButDialogueIsKept() {
        fun region(text: String, left: Int, top: Int, right: Int, bottom: Int) =
            dev.chaldea.ocr.TextRegion(text, dev.chaldea.ocr.TextBounds(left, top, right, bottom))
        val first = region("ようこそ、人類の未来へ。", 260, 580, 890, 622)
        val ruby = region("じんりけいぞくほしょうきかん", 405, 625, 615, 643)
        val base = region("ここは人理継続保障機関", 260, 638, 655, 682)
        val short = region("はい", 260, 520, 320, 562)
        org.junit.Assert.assertEquals(
            listOf(first, base, short),
            GameTextLayout.withoutRuby(listOf(first, ruby, base, short)),
        )
    }
}
