package com.sebinis2011.chaldeatranslator.screen

/**
 * Decides when the screen is worth reading again. It behaves like a reader:
 * look right after the player taps to continue, then rest while the same text
 * stays on screen. OCR that never rests is what heats the phone.
 */
class ReadPacer(
    private val fastMs: Long = 1_200,
    private val restMs: Long = 4_800,
    private val typingMs: Long = 600,
) {
    enum class Reading { SAME, UNSTABLE, NEW }

    private var gapMs = fastMs
    private var notBefore = 0L
    private var unstableInARow = 0

    /** A tap not yet followed by a reading. */
    var tapPending = false
        @Synchronized get
        private set

    /** The player touched the game: new text is probably being typed out. */
    @Synchronized
    fun onTap(now: Long) {
        gapMs = fastMs
        notBefore = now + typingMs
        unstableInARow = 0
        tapPending = true
    }

    @Synchronized
    fun onReading(reading: Reading) {
        tapPending = false
        unstableInARow = if (reading == Reading.UNSTABLE) unstableInARow + 1 else 0
        gapMs = if (reading == Reading.SAME) minOf(gapMs * 2, restMs) else fastMs
    }

    /**
     * [confirming] asks for the quick second look at new text; a screen that
     * never settles loses that privilege instead of being read back to back.
     */
    @Synchronized
    fun mayRead(now: Long, lastReadAt: Long, confirming: Boolean): Boolean = when {
        now < notBefore -> false
        confirming && unstableInARow <= MAX_QUICK_LOOKS -> true
        else -> now - lastReadAt >= gapMs
    }

    private companion object {
        const val MAX_QUICK_LOOKS = 3
    }
}
