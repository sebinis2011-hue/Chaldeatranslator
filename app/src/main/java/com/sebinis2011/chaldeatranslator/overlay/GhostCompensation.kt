package com.sebinis2011.chaldeatranslator.overlay

import kotlin.math.roundToInt

/**
 * Android 12+ only passes taps through our overlay when it is at most 80 %
 * opaque, so 20 % of the original text bleeds through. The clean capture tells
 * us what is underneath, so the patch is painted with the colour that, once
 * blended by the system, gives the wanted one:
 * shown = alpha * painted + (1 - alpha) * under.
 */
internal object GhostCompensation {
    fun pixel(wanted: Int, under: Int, alpha: Float): Int {
        fun channel(shift: Int): Int {
            val w = (wanted ushr shift) and 0xFF
            val u = (under ushr shift) and 0xFF
            return ((w - (1f - alpha) * u) / alpha).roundToInt().coerceIn(0, 255) shl shift
        }
        return (0xFF shl 24) or channel(16) or channel(8) or channel(0)
    }
}
