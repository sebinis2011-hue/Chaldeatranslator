package com.sebinis2011.chaldeatranslator.translation

import com.sebinis2011.chaldeatranslator.inference.InferenceEngine
import com.sebinis2011.chaldeatranslator.inference.RuntimeInfo
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationPipelineTest {
    private val glossary = GlossaryDocument(
        metadata = GlossaryMetadata(name = "Test Fate Glossary"),
        terms = listOf(
            GlossaryTerm(
                id = "command_spell",
                source = listOf("Command Spell"),
                target = "Command Spell",
                mode = "fixed"
            ),
            GlossaryTerm(
                id = "edmond_dantes",
                source = listOf("エドモン・ダンテス", "Edmond Dantès"),
                target = "Edmond Dantès",
                mode = "preserve"
            ),
            GlossaryTerm(
                id = "chateau_dif",
                source = listOf("シャトー・ディフ", "Château d'If"),
                target = "Château d'If",
                mode = "preserve"
            ),
            GlossaryTerm(
                id = "prison_tower_event",
                source = listOf("監獄塔", "Prison Tower"),
                target = "Prison Tower",
                mode = "contextual"
            ),
            GlossaryTerm(
                id = "avenger",
                source = listOf("アヴェンジャー", "Avenger"),
                target = "Avenger",
                mode = "preserve"
            )
        )
    )

    @Test
    fun translatesWithoutCallingOptionalReviewerByDefault() = runBlocking {
        val engine = FakeInferenceEngine(
            "Hola, Master. Usa tu Command Spell.",
            "This must not be requested."
        )
        val result = TranslationPipeline(engine, glossary).translate(
            TranslationInput("Master, use your Command Spell.")
        )

        assertEquals(1, engine.prompts.size)
        assertNull(result.review)
        assertTrue(result.validation.valid)
        assertTrue(engine.prompts.single().contains("español latino"))
    }

    @Test
    fun runsAdvisoryReviewSequentiallyOnTheSameEngine() = runBlocking {
        val engine = FakeInferenceEngine(
            "Hola, Master. Usa tu Command Spell.",
            "SIN OBSERVACIONES"
        )
        val result = TranslationPipeline(engine, glossary).translate(
            TranslationInput(
                text = "Master, use your Command Spell.",
                character = "Ritsuka",
                context = "A battle scene.",
                requestReview = true
            )
        )

        assertEquals(2, engine.prompts.size)
        assertTrue(engine.prompts[1].contains("REVISIÓN DE CALIDAD"))
        assertTrue(engine.prompts[1].contains("Ritsuka"))
        assertTrue(engine.prompts[1].contains("Hola, Master."))
        assertEquals("Hola, Master. Usa tu Command Spell.", result.translation)
        assertNotNull(result.review)
        assertTrue(result.review!!.completed)
        assertEquals("SIN OBSERVACIONES", result.review.feedback)
    }

    @Test
    fun reviewerFailureDoesNotDiscardSuccessfulTranslation() = runBlocking {
        val engine = FakeInferenceEngine("Hola, Master.", failureOnCall = 2)
        val result = TranslationPipeline(engine, glossary).translate(
            TranslationInput("Hello, Master.", requestReview = true)
        )

        assertEquals("Hola, Master.", result.translation)
        assertNotNull(result.review)
        assertFalse(result.review!!.completed)
        assertNotNull(result.review.error)
    }

    @Test
    fun rejectsBlankInputBeforeInference() = runBlocking {
        val engine = FakeInferenceEngine("unused")
        try {
            TranslationPipeline(engine, glossary).translate(TranslationInput("  "))
            throw AssertionError("Expected blank input to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(engine.prompts.isEmpty())
        }
    }


    @Test
    fun selectedModelAdapterBuildsTheInferencePrompt() = runBlocking {
        val engine = FakeInferenceEngine("Hola.")
        TranslationPipeline(
            engine,
            glossary,
            TranslationModelCatalog.get(ModelId.HY_MT3_1_8B)
        ).translate(TranslationInput("マーリンだ。", context = "Merlin is speaking."))

        assertTrue(engine.prompts.single().contains("Translate the following text into Spanish"))
        assertTrue(engine.prompts.single().contains("Merlin is speaking."))
        assertEquals(768, engine.tokenLimits.single())
    }


    @Test
    fun translationOnlyModelDoesNotReceiveChatStyleReviewPrompt() = runBlocking {
        val engine = FakeInferenceEngine("Hola.")
        val result = TranslationPipeline(
            engine,
            glossary,
            TranslationModelCatalog.get(ModelId.PLAMO3_0_8B)
        ).translate(TranslationInput("こんにちは", requestReview = true))

        assertEquals(1, engine.prompts.size)
        assertNotNull(result.review)
        assertFalse(result.review!!.completed)
    }


    @Test
    fun prisonTowerProfileAddsDantesChronologyAndGlossaryContext() = runBlocking {
        val engine = FakeInferenceEngine("¿Alguna vez has muerto?")
        TranslationPipeline(engine, glossary).translate(
            TranslationInput(
                text = "死んだコトはあるか？",
                eventProfile = FgoStoryProfile.PRISON_TOWER
            )
        )

        val prompt = engine.prompts.single()
        assertTrue(prompt.contains("PRISON TOWER"))
        assertTrue(prompt.contains("Edmond Dantès"))
        assertTrue(prompt.contains("Château d'If"))
        assertTrue(prompt.contains("antes de la Singularity Final"))
        assertTrue(prompt.contains("No adelantes spoilers"))
        assertTrue(prompt.contains("Terminología obligatoria") || prompt.contains("Reference the following translations:"))
        assertTrue(prompt.contains("Edmond Dantès"))
        assertTrue(prompt.contains("Château d'If"))
        assertTrue(prompt.contains("Avenger"))
    }

    private class FakeInferenceEngine(
        private val translation: String,
        private val review: String = "",
        private val failureOnCall: Int? = null
    ) : InferenceEngine {
        val prompts = mutableListOf<String>()
        val tokenLimits = mutableListOf<Int>()

        override suspend fun loadModel(modelFile: File) = Unit

        override suspend fun translate(prompt: String, maxTokens: Int): String {
            prompts += prompt
            tokenLimits += maxTokens
            if (prompts.size == failureOnCall) error("simulated inference failure")
            return if (prompts.size == 1) translation else review
        }

        override suspend fun cancel() = Unit
        override suspend fun unloadModel() = Unit
        override fun runtimeInfo() = RuntimeInfo("fake", true)
    }
}
