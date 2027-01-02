package com.sebinis2011.chaldeatranslator.screen

import org.junit.Assert.assertEquals
import org.junit.Test

class StableSubsetTest {
    @Test
    fun aRestlessFragmentDoesNotBlockTheRestForever() {
        val subset = StableSubset()
        assertEquals(emptySet<String>(), subset.onReading(listOf("line", "t1"), false))
        assertEquals(emptySet<String>(), subset.onReading(listOf("line", "t2"), false))
        assertEquals(setOf("line"), subset.onReading(listOf("line", "t3"), false))
        assertEquals(emptySet<String>(), subset.onReading(listOf("line", "t3"), true))
    }
}
