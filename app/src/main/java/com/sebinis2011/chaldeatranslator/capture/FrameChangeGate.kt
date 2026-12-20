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
            old.size != samples.size ||
            samples.indices.count {
                kotlin.math.abs(samples[it] - old[it]) >= luminanceThreshold
            } >= minimumChangedSamples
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
