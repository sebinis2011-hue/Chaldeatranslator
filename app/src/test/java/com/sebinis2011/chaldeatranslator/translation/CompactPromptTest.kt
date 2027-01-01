package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `a term inside a longer term is not repeated`() {
        val nested = glossary.copy(
            terms = listOf(
                GlossaryTerm("magecraft", listOf("魔術"), "hechicería", "fixed"),
                GlossaryTerm("magus", listOf("魔術師"), "hechicero", "fixed"),
            )
        )

        val only = TranslationCore.buildCompactPrompt("魔術師だ。", nested)
        val both = TranslationCore.buildCompactPrompt("魔術師の魔術だ。", nested)

        assertTrue("魔術師 translates to hechicero" in only)
        assertFalse("魔術 translates to" in only)
        assertTrue("魔術 translates to hechicería" in both)
    }

    @Test
    fun `leading dashes of announcements survive translation`() {
        assertEquals("———Secuencia", TranslationCore.keepLeadingDashes("一一一塩基配列", "Secuencia"))
        assertEquals("———Secuencia", TranslationCore.keepLeadingDashes("———塩基配列", "- Secuencia"))
        assertEquals("Secuencia", TranslationCore.keepLeadingDashes("一人で来た", "Secuencia"))
    }

    @Test
    fun `spanish accents and opening marks are restored`() {
        assertEquals(
            "La organización tomó una decisión. ¿Estás listo? ¡Vamos!",
            TranslationCore.tidySpanish("La organizacion tomó una decision. Estás listo? Vamos!"),
        )
        assertEquals(
            "Passion Lip, ¿dónde estás? ———Misión.",
            TranslationCore.tidySpanish("Passion Lip, ¿dónde estás? ———Misión."),
        )
    }
}
