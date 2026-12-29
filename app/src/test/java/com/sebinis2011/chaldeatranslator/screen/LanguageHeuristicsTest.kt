package com.sebinis2011.chaldeatranslator.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageHeuristicsTest {

    @Test
    fun detectsJapaneseDialogue() {
        assertEquals("ja", LanguageHeuristics.dominantScript("セイバー、出撃します！"))
        assertEquals("ja", LanguageHeuristics.dominantScript("聖杯戦争の開始です。"))
    }

    @Test
    fun detectsEnglishInterfaceText() {
        assertEquals("en", LanguageHeuristics.dominantScript("Master, the battle begins now."))
    }

    @Test
    fun tiesResolveToJapanese() {
        // A block whose script counter ties or leans Japanese is Japanese:
        // FGO Japanese blocks always contain kana or CJK ideographs.
        assertEquals("ja", LanguageHeuristics.dominantScript("マス"))
    }

    @Test
    fun digitsAndPunctuationAreIgnored() {
        assertNull(LanguageHeuristics.dominantScript("12345 !!! ???"))
        assertNull(LanguageHeuristics.dominantScript(""))
    }
}
