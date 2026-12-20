package com.sebinis2011.chaldeatranslator.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundPatchEstimatorTest {
    @Test fun estimatesFlatPanelColorEvenWhenTextIsInsideCrop() {
        val background = 0xff26313f.toInt()
        val pixels = IntArray(20 * 16) { background }
        for (y in 5..10) for (x in 6..13) pixels[y * 20 + x] = 0xffffffff.toInt()

        val estimate = BackgroundPatchEstimator.estimate(pixels, 20, 16, 2)

        assertNotNull(estimate)
        assertEquals(background, estimate!!.color)
        assertEquals(0, estimate.meanAbsoluteDeviation)
    }

    @Test fun marksStronglyTexturedBordersAsNonUniform() {
        val pixels = IntArray(20 * 16) { index ->
            if (index % 2 == 0) 0xff101010.toInt() else 0xffeeeeee.toInt()
        }
        val estimate = BackgroundPatchEstimator.estimate(pixels, 20, 16, 2)

        assertNotNull(estimate)
        assertTrue(estimate!!.meanAbsoluteDeviation > 18)
    }
}
