package com.sebinis2011.chaldeatranslator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ScreenBlocksFingerprintTest {
    @Test
    fun identicalTextAtDifferentCoordinatesHasDifferentFingerprint() {
        val first = listOf(FingerprintBlock("こんにちは", 10, 20, 100, 60))
        val moved = listOf(FingerprintBlock("こんにちは", 10, 120, 100, 160))

        assertNotEquals(
            screenBlocksFingerprint(first, 400, 800),
            screenBlocksFingerprint(moved, 400, 800),
        )
    }

    @Test
    fun duplicateTextAtDifferentCoordinatesRemainsDistinct() {
        val blocks = listOf(
            FingerprintBlock("はい", 10, 20, 60, 50),
            FingerprintBlock("はい", 10, 100, 60, 130),
        )

        val fingerprint = screenBlocksFingerprint(blocks, 400, 800)

        assertEquals(2, fingerprint.lines().size)
        assertNotEquals(fingerprint.lines()[0], fingerprint.lines()[1])
    }

    @Test
    fun sameSceneAtProportionallyScaledResolutionHasSameFingerprint() {
        val low = listOf(FingerprintBlock("マスター", 10, 20, 110, 60))
        val high = listOf(FingerprintBlock("マスター", 20, 40, 220, 120))

        assertEquals(
            screenBlocksFingerprint(low, 400, 800),
            screenBlocksFingerprint(high, 800, 1600),
        )
    }

    @Test
    fun textChangeStillChangesFingerprint() {
        val first = listOf(FingerprintBlock("こんにちは", 10, 20, 100, 60))
        val changed = listOf(FingerprintBlock("さようなら", 10, 20, 100, 60))

        assertNotEquals(
            screenBlocksFingerprint(first, 400, 800),
            screenBlocksFingerprint(changed, 400, 800),
        )
    }
}
