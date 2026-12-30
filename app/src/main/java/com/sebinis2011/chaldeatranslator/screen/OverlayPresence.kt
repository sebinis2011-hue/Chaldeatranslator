package com.sebinis2011.chaldeatranslator.screen

import kotlin.math.abs

/**
 * Retires translations whose source line left the screen, even when the new
 * scene never produces two identical readings (typing text, animated icons).
 */
class OverlayPresence(private val maxMisses: Int = 2) {
    private val misses = HashMap<OverlayBlockKey, Int>()

    /** Returns the shown keys absent from [maxMisses] consecutive readings. */
    fun update(shown: Collection<OverlayBlockKey>, read: Collection<OverlayBlockKey>): List<OverlayBlockKey> {
        misses.keys.retainAll(shown.toSet())
        return shown.filter { key ->
            if (read.any { sameLine(key, it) }) {
                misses.remove(key)
                false
            } else {
                val count = (misses[key] ?: 0) + 1
                misses[key] = count
                count >= maxMisses
            }
        }.onEach { misses.remove(it) }
    }

    /** OCR boxes jitter by a few pixels, which may cross a position bucket. */
    private fun sameLine(a: OverlayBlockKey, b: OverlayBlockKey): Boolean =
        a.normalizedText == b.normalizedText &&
            abs(a.xBucket - b.xBucket) <= 1 && abs(a.yBucket - b.yBucket) <= 1
}
