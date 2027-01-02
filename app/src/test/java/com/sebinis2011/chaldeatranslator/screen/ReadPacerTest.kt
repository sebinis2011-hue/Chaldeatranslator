package com.sebinis2011.chaldeatranslator.screen

import com.sebinis2011.chaldeatranslator.screen.ReadPacer.Reading
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadPacerTest {
    @Test fun restsWhileTheSameTextStaysAndWakesOnATap() {
        val pacer = ReadPacer()
        repeat(5) { pacer.onReading(Reading.SAME) }
        assertFalse(pacer.mayRead(now = 4_000, lastReadAt = 0, confirming = false))
        assertTrue(pacer.mayRead(now = 4_800, lastReadAt = 0, confirming = false))

        pacer.onTap(now = 10_000)
        assertTrue(pacer.tapPending)
        assertFalse(pacer.mayRead(now = 10_500, lastReadAt = 9_000, confirming = true))
        assertTrue(pacer.mayRead(now = 10_600, lastReadAt = 9_000, confirming = false))
        pacer.onReading(Reading.NEW)
        assertFalse(pacer.tapPending)
    }

    @Test fun aScreenThatNeverSettlesIsNotReadBackToBack() {
        val pacer = ReadPacer()
        pacer.onReading(Reading.UNSTABLE)
        assertTrue(pacer.mayRead(now = 250, lastReadAt = 0, confirming = true))
        repeat(3) { pacer.onReading(Reading.UNSTABLE) }
        assertFalse(pacer.mayRead(now = 250, lastReadAt = 0, confirming = true))
        assertTrue(pacer.mayRead(now = 1_200, lastReadAt = 0, confirming = true))
    }
}
