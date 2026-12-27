package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.*
import org.junit.Test

class TranslationCoreTest {
    private val glossary = GlossaryDocument(
        terms = listOf(
            GlossaryTerm("noble_phantasm", listOf("Noble Phantasm"), "Noble Phantasm", "fixed"),
            GlossaryTerm("master", listOf("Master"), "Master", "preserve")
        )
    )

    @Test fun promptIncludesOnlyRelevantGlossaryTerms() {
        val prompt = TranslationCore.buildPrompt("The Master used a Noble Phantasm.", glossary)
        assertTrue(prompt.contains("Noble Phantasm"))
        assertTrue(prompt.contains("Master"))
        assertFalse(prompt.contains("Grail"))
    }

    @Test fun validatorDetectsMissingFixedTerm() {
        val result = TranslationCore.validate(
            "The Master used a Noble Phantasm.",
            "El mago usó su fantasma noble.",
            glossary
        )
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("Noble Phantasm") })
    }

    @Test fun validatorAcceptsProtectedTerms() {
        val result = TranslationCore.validate(
            "The Master used a Noble Phantasm.",
            "El Master utilizó un Noble Phantasm.",
            glossary
        )
        assertTrue(result.valid)
    }

    @Test fun rejectsBlankSource() {
        val result = TranslationCore.validate(" ", "texto", glossary)
        assertFalse(result.valid)
    }

    @Test fun promptsForDifferentDialoguesShareTheStablePreamble() {
        // The native engine reuses the KV cache for the identical prefix of
        // consecutive prompts, so the stable instructions must come before the
        // volatile glossary/source block for that speed-up to pay off.
        val emptyGlossary = GlossaryDocument(terms = emptyList())
        val first = TranslationCore.buildPrompt("ここから先へ進むのですね", emptyGlossary)
        val second = TranslationCore.buildPrompt("足元に気をつけて", emptyGlossary)
        val shared = first.commonPrefixWith(second)
        val sourceHeader = first.indexOf("TEXTO ORIGINAL")
        assertTrue(sourceHeader > 0)
        assertTrue("El preámbulo estable debe cubrir las instrucciones", shared.length >= sourceHeader)
    }

    @Test fun stableStoryContextPrecedesVolatileGlossaryTerms() {
        // Ordering matters for KV reuse: the story context and speaker are stable
        // across a whole scene, so they must come before the per-line glossary
        // terms, otherwise every line invalidates the cached prefix.
        val prisonTowerGlossary = GlossaryDocument(
            terms = listOf(
                GlossaryTerm("edmond_dantes", listOf("Edmond Dantès"), "Edmond Dantès", "fixed")
            )
        )
        val prompt = TranslationCore.buildPrompt(
            "令呪を使い、宝具を解放する。",
            prisonTowerGlossary,
            context = "CONTEXTO DE HISTORIA ACTIVO: FGO - PRISON TOWER",
            character = "Edmond Dantès",
            forcedGlossaryTermIds = setOf("edmond_dantes")
        )
        val contextAt = prompt.indexOf("Contexto narrativo de referencia")
        val glossaryAt = prompt.indexOf("Terminología obligatoria")
        assertTrue(contextAt > 0)
        assertTrue(glossaryAt > 0)
        assertTrue("El contexto estable debe preceder al glosario variable", contextAt < glossaryAt)
    }

    @Test fun outputBudgetGrowsWithSourceButStaysBounded() {
        // A short line that used to run for minutes now gets a small, bounded
        // budget; a long paragraph gets proportionally more room, but never an
        // unbounded one.
        val short = TranslationCore.outputTokenBudget("¿Has envidiado a alguien alguna vez?")
        assertTrue(short in 64..640)
        val long = TranslationCore.outputTokenBudget("a".repeat(2000))
        assertTrue(long >= short)
        assertEquals(640, long)
    }

    @Test fun outputBudgetNeverDropsBelowTheFloor() {
        assertEquals(64, TranslationCore.outputTokenBudget(""))
        assertEquals(64, TranslationCore.outputTokenBudget("はい"))
    }

    @Test fun promptLeadsWithTheOfficialModelInstruction() {
        // Los GGUF de traducción (HY-MT / Index-Translate) son completion-style:
        // el prompt debe empezar por el disparo oficial en inglés, no por una
        // cabecera en español, o el modelo devuelve vacío.
        val prompt = TranslationCore.buildPrompt("足元に気をつけて", GlossaryDocument(terms = emptyList()))
        assertTrue(prompt.startsWith("Translate the following segment into"))
        assertTrue(prompt.contains("without additional explanation"))
    }

    @Test fun fallbackPromptMatchesTheDocumentedMinimalFormat() {
        val source = "令呪を使い、宝具を解放する。"
        val prompt = TranslationCore.buildFallbackPrompt(source)
        assertTrue(prompt.startsWith("Translate the following segment into"))
        assertTrue(prompt.contains("without additional explanation"))
        assertTrue(prompt.endsWith(source))
    }

    @Test fun detectsPromptEcho() {
        // El modelo a veces devuelve el propio prompt en vez de traducir; eso se
        // trata como salida vacía para reintentar con el prompt mínimo.
        assertTrue(TranslationCore.isPromptEcho("INSTRUCCIONES DE TRADUCCIÓN\n- Traduce al español latino natural (es-419)."))
        assertTrue(TranslationCore.isPromptEcho("Translate the following segment into natural Latin American Spanish"))
        assertFalse(TranslationCore.isPromptEcho("¿Alguna vez has envidiado a alguien?"))
        assertFalse(TranslationCore.isPromptEcho(""))
    }
    @Test
    fun forcedGlossaryIdsIncludeTermsAbsentFromTheOcrLine() {
        val storyGlossary = GlossaryDocument(
            terms = listOf(
                GlossaryTerm(
                    "edmond_dantes",
                    listOf("エドモン・ダンテス", "Edmond Dantès"),
                    "Edmond Dantès",
                    "preserve"
                )
            )
        )
        val source = "死んだコトはあるか？"
        val ordinaryPrompt = TranslationCore.buildPrompt(source, storyGlossary)
        val profilePrompt = TranslationCore.buildPrompt(
            source,
            storyGlossary,
            forcedGlossaryTermIds = setOf("edmond_dantes")
        )

        assertFalse(ordinaryPrompt.contains("Terminología obligatoria"))
        assertTrue(profilePrompt.contains("Terminología obligatoria"))
        assertTrue(profilePrompt.contains("Edmond Dantès"))
    }

}
