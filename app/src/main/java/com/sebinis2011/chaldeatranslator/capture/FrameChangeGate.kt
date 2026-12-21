package com.sebinis2011.chaldeatranslator.capture

/**
 * Allocation-bounded luminance gate. Retains only the previous small sample grid.
 *
 * Dialogue text is revealed character by character, so the last characters can
 * change fewer samples than the threshold and would never trigger an OCR pass.
 * After a change, the gate therefore lets one more frame through once the image
 * has been quiet for [settleMillis], so the finished text is always recognized.
 */
internal class FrameChangeGate(
    private val minimumChangedSamples: Int = 3,
    private val luminanceThreshold: Int = 12,
    private val settleMillis: Long = 900L,
) {
    private var previous: IntArray? = null
    private var previousWidth = 0
    private var previousHeight = 0
    private var settlePending = false
    private var lastProcessedAt = 0L

    init {
        require(minimumChangedSamples > 0)
        require(luminanceThreshold in 1..255)
        require(settleMillis >= 0)
    }

    /** [nowMillis] is a monotonic clock; pass a negative value to disable settle re-checks. */
    @Synchronized
    fun shouldProcess(width: Int, height: Int, samples: IntArray, nowMillis: Long = -1L): Boolean {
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
            settlePending = nowMillis >= 0
            lastProcessedAt = nowMillis
            return true
        }
        if (settlePending && nowMillis >= 0 && nowMillis - lastProcessedAt >= settleMillis) {
            settlePending = false
            previous = samples.copyOf()
            return true
        }
        return false
    }

    @Synchronized
    fun reset() {
        previous = null
        previousWidth = 0
        previousHeight = 0
        settlePending = false
        lastProcessedAt = 0L
    }
}
