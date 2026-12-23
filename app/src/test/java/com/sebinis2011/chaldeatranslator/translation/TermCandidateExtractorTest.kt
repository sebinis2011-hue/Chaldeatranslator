package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermCandidateExtractorTest {

    @Test
    fun extractsAKatakanaCharacterNameIncludingTheMiddleDot() {
        val found = TermCandidateExtractor.extract(
            listOf("私はグランドキャスター・マーリンお兄さん。術師の中の魔術師だ!"),
            emptySet()
        )
        assertTrue(found.contains("グランドキャスター・マーリン"))
    }

    @Test
    fun ignoresCommonInterfaceWords() {
        val found = TermCandidateExtractor.extract(listOf("こんにちは、マスター。"), emptySet())
        assertFalse("Las palabras de interfaz no deben proponerse", found.contains("マスター"))
    }

    @Test
    fun ignoresTermsThatAreAlreadyKnown() {
        val found = TermCandidateExtractor.extract(listOf("マシュ、行きましょう"), setOf("マシュ"))
        assertFalse(found.contains("マシュ"))
    }

    @Test
    fun removesDuplicatesAcrossLines() {
        val found = TermCandidateExtractor.extract(
            listOf("オジマンディアス", "またオジマンディアスだ"),
            emptySet()
        )
        assertEquals(listOf("オジマンディアス"), found)
    }

    @Test
    fun ignoresSingleCharactersAndBarePunctuationRuns() {
        val found = TermCandidateExtractor.extract(listOf("あ、・ー。"), emptySet())
        assertTrue(found.isEmpty())
    }
}
