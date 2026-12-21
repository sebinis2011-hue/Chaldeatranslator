package com.sebinis2011.chaldeatranslator.capture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameChangeGateTest {
    @Test fun processesFirstFrame() {
        val gate = FrameChangeGate()
        assertTrue(gate.shouldProcess(100, 80, IntArray(96) { 40 }))
    }

    @Test fun skipsIdenticalFrame() {
        val gate = FrameChangeGate()
        val frame = IntArray(96) { 80 }
        assertTrue(gate.shouldProcess(100, 80, frame))
        assertFalse(gate.shouldProcess(100, 80, frame.copyOf()))
    }

    @Test fun ignoresSmallLuminanceNoise() {
        val gate = FrameChangeGate(luminanceThreshold = 12)
        gate.shouldProcess(100, 80, IntArray(96) { 80 })
        assertFalse(gate.shouldProcess(100, 80, IntArray(96) { 85 }))
    }

    @Test fun detectsSignificantChange() {
        val gate = FrameChangeGate()
        gate.shouldProcess(100, 80, IntArray(96) { 80 })
        val changed = IntArray(96) { 80 }
        changed[30] = 130
        changed[31] = 130
        changed[32] = 130
        assertTrue(gate.shouldProcess(100, 80, changed))
    }

    @Test fun comparesAgainstLastProcessedFrame() {
        val gate = FrameChangeGate()
        gate.shouldProcess(100, 80, IntArray(96) { 80 })
        assertFalse(gate.shouldProcess(100, 80, IntArray(96) { 85 }))
        assertFalse(gate.shouldProcess(100, 80, IntArray(96) { 90 }))
        assertTrue(gate.shouldProcess(100, 80, IntArray(96) { 95 }))
    }

    @Test fun resetForcesFreshFrame() {
        val gate = FrameChangeGate()
        val frame = IntArray(96) { 80 }
        gate.shouldProcess(100, 80, frame)
        gate.reset()
        assertTrue(gate.shouldProcess(100, 80, frame))
    }

    @Test fun settleRecheckCapturesFinalTypewriterCharacters() {
        val gate = FrameChangeGate(settleMillis = 900)
        val base = IntArray(96) { 80 }
        assertTrue(gate.shouldProcess(100, 80, base, nowMillis = 1000))
        // Last glyphs change fewer samples than the threshold: not a "change".
        val almost = base.copyOf().also { it[10] = 200 }
        assertFalse(gate.shouldProcess(100, 80, almost, nowMillis = 1400))
        assertTrue(gate.shouldProcess(100, 80, almost, nowMillis = 2000))
        // Only one settle pass per change.
        assertFalse(gate.shouldProcess(100, 80, almost, nowMillis = 3000))
    }

    @Test fun settleRecheckDisabledWithoutClock() {
        val gate = FrameChangeGate(settleMillis = 0)
        val frame = IntArray(96) { 80 }
        assertTrue(gate.shouldProcess(100, 80, frame))
        assertFalse(gate.shouldProcess(100, 80, frame))
    }
}
