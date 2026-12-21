package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationOutputSanitizerTest {
    @Test
    fun removesCompleteThinkBlockAndKeepsFinalTranslation() {
        assertEquals(
            "¿Alguna vez has muerto?",
            TranslationOutputSanitizer.clean("<think>Let me reason about the Japanese.</think> ¿Alguna vez has muerto?")
        )
    }

    @Test
    fun removesUnclosedThinkBlockInsteadOfLeakingReasoning() {
        assertEquals(
            "Hola, Maestro.",
            TranslationOutputSanitizer.clean("Hola, Maestro. <think>private reasoning that never closed")
        )
    }

    @Test
    fun removesOrphanTagsAndPlamoControlTokens() {
        assertEquals(
            "Hola.",
            TranslationOutputSanitizer.clean("</think> <|plamo:tag|> Hola. <|plamo:bos|>")
        )
    }

    @Test
    fun keepsNormalTextWithoutReasoningMarkers() {
        assertEquals(
            "La batalla ha terminado.",
            TranslationOutputSanitizer.clean("La batalla ha terminado.")
        )
    }
}
