package com.sebinis2011.chaldeatranslator.screen

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayPresenceTest {
    private val old = OverlayBlockKey("接続。", 80, 41)

    @Test
    fun staleLineLeavesEvenWhenNewReadingsKeepChanging() {
        val presence = OverlayPresence()
        assertEquals(emptyList<OverlayBlockKey>(), presence.update(listOf(old), listOf(OverlayBlockKey("塩", 20, 37))))
        assertEquals(listOf(old), presence.update(listOf(old), listOf(OverlayBlockKey("塩基", 21, 37))))
    }

    @Test
    fun oneDroppedReadingOrBoxJitterKeepsTheTranslation() {
        val presence = OverlayPresence()
        presence.update(listOf(old), emptyList())
        assertEquals(emptyList<OverlayBlockKey>(), presence.update(listOf(old), listOf(old.copy(xBucket = 81))))
        assertEquals(emptyList<OverlayBlockKey>(), presence.update(listOf(old), emptyList()))
    }
}
