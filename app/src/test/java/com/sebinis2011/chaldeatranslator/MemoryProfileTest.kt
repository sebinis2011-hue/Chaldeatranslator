package com.sebinis2011.chaldeatranslator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryProfileTest {
    @Test fun oneGbDeviceGetsSmallContextAndSingleEngine() {
        val p = MemoryProfile.forTotalRamMb(900)
        assertEquals(1024, p.contextSize); assertTrue(p.singleOcrEngine); assertEquals(1, p.ocrThreads)
    }
    @Test fun eightGbDeviceKeepsFullSettings() {
        val p = MemoryProfile.forTotalRamMb(7800)
        assertEquals(2048, p.contextSize); assertFalse(p.singleOcrEngine)
    }
    @Test fun unknownRamKeepsFullSettings() {
        assertEquals(2048, MemoryProfile.forTotalRamMb(0).contextSize)
    }
    @Test fun threeGbBoundaryIsNotLow() {
        assertEquals(2048, MemoryProfile.forTotalRamMb(3072).contextSize)
        assertEquals(1024, MemoryProfile.forTotalRamMb(3071).contextSize)
    }
}
