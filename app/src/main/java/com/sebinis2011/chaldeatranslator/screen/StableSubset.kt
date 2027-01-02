package com.sebinis2011.chaldeatranslator.screen

/**
 * On a full screen some fragment (a timer, animated art) can differ in every
 * reading, so the screen as a whole never repeats. After a few such readings the
 * blocks that did repeat are translated instead of waiting forever.
 */
class StableSubset(private val patience: Int = 3) {
    private var previous: Set<Any> = emptySet()
    private var streak = 0

    /** Keys to translate although the whole screen differs from the last reading. */
    fun <K : Any> onReading(keys: Collection<K>, screenRepeated: Boolean): Set<K> {
        val repeated = keys.filterTo(LinkedHashSet()) { it in previous }
        previous = keys.toHashSet()
        streak = if (screenRepeated) 0 else streak + 1
        return if (streak >= patience) repeated else emptySet()
    }
}
