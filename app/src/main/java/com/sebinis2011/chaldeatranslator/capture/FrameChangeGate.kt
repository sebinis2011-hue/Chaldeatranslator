package com.sebinis2011.chaldeatranslator.capture

/** Allocation-bounded luminance gate. Retains only the previous small sample grid. */
internal class FrameChangeGate(
    private val minimumChangedSamples: Int = 3,
    private val luminanceThreshold: Int = 12,
) {
    private var previous: IntArray? = null
    private var previousWidth = 0
    private var previousHeight = 0

    init {
        require(minimumChangedSamples > 0)
        require(luminanceThreshold in 1..255)
    }

    @Synchronized
    fun shouldProcess(width: Int, height: Int, samples: IntArray): Boolean {
        require(width > 0 && height > 0)
        require(samples.isNotEmpty())
        val old = previous
        val changed = old == null || width != previousWidth || height != previousHeight ||
            old.size != samples.size || run {
                var comparableSamples = 0
                var changedSamples = 0
                samples.indices.forEach { index ->
                    // Negative samples are intentionally masked overlay pixels.
                    // Ignore them so our own translated layer cannot retrigger OCR.
                    val current = samples[index]
                    val previousValue = old[index]
                    if (current >= 0 && previousValue >= 0) {
                        comparableSamples++
                        if (kotlin.math.abs(current - previousValue) >= luminanceThreshold) {
                            changedSamples++
                        }
                    }
                }
                comparableSamples > 0 && changedSamples >= minimumChangedSamples
            }
        if (changed) {
            previous = samples.copyOf()
            previousWidth = width
            previousHeight = height
        }
        return changed
    }

    @Synchronized
    fun reset() {
        previous = null
        previousWidth = 0
        previousHeight = 0
    }
}
