package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactPromptTest {
    private val glossary = GlossaryDocument(
        terms = listOf(
            GlossaryTerm("command_spell", listOf("Command Spell", "令呪"), "Command Spell", "fixed"),
            GlossaryTerm("grail", listOf("聖杯"), "Santo Grial", "fixed"),
        )
    )

    @Test fun listsOnlyTermsOfTheLineAndEndsWithTheSource() {
        val prompt = TranslationCore.buildCompactPrompt("令呪を使ってください！", glossary)
        assertEquals(
            "Reference the following translations:\n令呪 translates to Command Spell\n\n" +
                TranslationCore.officialInstruction() + "\n令呪を使ってください！",
            prompt,
        )
    }

    @Test fun plainLineNeedsOnlyTheOfficialTrigger() {
        val prompt = TranslationCore.buildCompactPrompt("足元に気をつけて", glossary)
        assertEquals(TranslationCore.buildFallbackPrompt("足元に気をつけて"), prompt)
        assertTrue(prompt.length < 200)
    }
}
