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
        if (old == null || width != previousWidth || height != previousHeight ||
            old.size != samples.size
        ) {
            previous = samples.copyOf()
            previousWidth = width
            previousHeight = height
            return true
        }

        var comparableSamples = 0
        var changedSamples = 0
        var revealedSamples = false
        var nextBaseline: IntArray? = null
        for (index in samples.indices) {
            val current = samples[index]
            val previousValue = old[index]
            when {
                // Negative samples are hidden by our own overlay. Preserve the last
                // visible baseline rather than treating our pixels as game changes.
                current < 0 -> Unit
                previousValue < 0 -> {
                    // A formerly covered sample has become visible again. Seed its
                    // baseline and request one clean OCR pass to catch text underneath.
                    val baseline = nextBaseline ?: old.copyOf().also { nextBaseline = it }
                    baseline[index] = current
                    revealedSamples = true
                }
                else -> {
                    comparableSamples++
                    if (kotlin.math.abs(current - previousValue) >= luminanceThreshold) {
                        changedSamples++
                    }
                }
            }
        }

        val changed = revealedSamples ||
            (comparableSamples > 0 && changedSamples >= minimumChangedSamples)
        if (changed) {
            previous = samples.copyOf()
            previousWidth = width
            previousHeight = height
        } else if (revealedSamples) {
            previous = nextBaseline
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
