package com.sebinis2011.chaldeatranslator.screen

import com.sebinis2011.chaldeatranslator.screen.ReadingStabilizer.Reading
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingStabilizerTest {
    private val box = IntBox(260, 580, 890, 680)
    private val first = Reading("ようこそ、人類の未来を語る資料館へ。", box)

    @Test fun oneMisreadGlyphAndJitterKeepThePreviousReading() {
        val stabilizer = ReadingStabilizer()
        stabilizer.stabilize(listOf(first))
        val again = Reading("ようこそ、人類の末来を語る資料館へ。", IntBox(264, 578, 884, 683))
        assertEquals(listOf(first), stabilizer.stabilize(listOf(again)))
        stabilizer.stabilize(emptyList())
        assertEquals(listOf(first), stabilizer.stabilize(listOf(again)))
    }

    @Test fun newTextAndMovedTextAreNotMerged() {
        val stabilizer = ReadingStabilizer()
        stabilizer.stabilize(listOf(first))
        val next = Reading("ここは人理継続保障機関 カルデア。", box)
        assertEquals(listOf(next), stabilizer.stabilize(listOf(next)))
        val moved = next.copy(box = IntBox(260, 200, 890, 300))
        assertEquals(listOf(moved), stabilizer.stabilize(listOf(moved)))
        val yes = Reading("はい", box)
        stabilizer.stabilize(listOf(yes))
        assertEquals("はあ", stabilizer.stabilize(listOf(yes.copy(text = "はあ"))).single().text)
    }
}
