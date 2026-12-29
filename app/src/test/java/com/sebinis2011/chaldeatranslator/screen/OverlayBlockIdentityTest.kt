package com.sebinis2011.chaldeatranslator.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class OverlayBlockIdentityTest {
    @Test
    fun sameTextAtDifferentPositionsGetsDifferentOverlayKeys() {
        val first = OverlayBlockIdentity.key("先輩、行きましょう", IntBox(80, 500, 380, 540))
        val second = OverlayBlockIdentity.key("先輩、行きましょう", IntBox(80, 620, 380, 660))
        assertNotEquals(first, second)
    }

    @Test
    fun smallOcrJitterKeepsTheSameOverlayKey() {
        val first = OverlayBlockIdentity.key("今日はいい天気", IntBox(80, 500, 280, 540))
        val jittered = OverlayBlockIdentity.key("今日はいい天気", IntBox(81, 501, 281, 541))
        assertEquals(first, jittered)
    }

    @Test
    fun whitespaceDifferencesDoNotCreateDifferentOverlayKeys() {
        val first = OverlayBlockIdentity.key("ここから 先へ", IntBox(80, 500, 280, 540))
        val second = OverlayBlockIdentity.key("ここから先へ", IntBox(80, 500, 280, 540))
        assertEquals(first, second)
    }
}
