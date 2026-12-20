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

    @Test fun ignoresChangesInsideMaskedOverlayPixels() {
        val gate = FrameChangeGate(minimumChangedSamples = 3, luminanceThreshold = 12)
        gate.shouldProcess(100, 80, IntArray(96) { 80 })
        val masked = IntArray(96) { 80 }
        for (index in 0 until 12) masked[index] = -1
        assertFalse(gate.shouldProcess(100, 80, masked))
    }

    @Test fun detectsChangesOutsideMaskedOverlayPixels() {
        val gate = FrameChangeGate(minimumChangedSamples = 3, luminanceThreshold = 12)
        gate.shouldProcess(100, 80, IntArray(96) { 80 })
        val changed = IntArray(96) { 80 }
        for (index in 0 until 12) changed[index] = -1
        changed[30] = 130
        changed[31] = 130
        changed[32] = 130
        assertTrue(gate.shouldProcess(100, 80, changed))
    }

    @Test fun requestsOneFrameWhenPreviouslyMaskedAreaBecomesVisible() {
        val gate = FrameChangeGate(minimumChangedSamples = 3, luminanceThreshold = 12)
        val first = IntArray(96) { 80 }
        for (index in 0 until 12) first[index] = -1
        assertTrue(gate.shouldProcess(100, 80, first))

        val revealed = IntArray(96) { 80 }
        assertTrue(gate.shouldProcess(100, 80, revealed))
        assertFalse(gate.shouldProcess(100, 80, revealed.copyOf()))
    }

    @Test fun resetForcesFreshFrame() {
        val gate = FrameChangeGate()
        val frame = IntArray(96) { 80 }
        gate.shouldProcess(100, 80, frame)
        gate.reset()
        assertTrue(gate.shouldProcess(100, 80, frame))
    }
}
