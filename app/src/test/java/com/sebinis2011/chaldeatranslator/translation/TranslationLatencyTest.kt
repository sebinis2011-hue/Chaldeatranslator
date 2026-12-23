package com.sebinis2011.chaldeatranslator.translation

import com.sebinis2011.chaldeatranslator.inference.InferenceEngine
import com.sebinis2011.chaldeatranslator.inference.RuntimeInfo
import com.sebinis2011.chaldeatranslator.ocr.DialogueBlockAssembler
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Functional, end-to-end coverage of the screen-translation path:
 *
 *   OCR fragments → whole dialogue box → translation → glossary validation.
 *
 * It also pins the latency contract: a dialogue line must never inherit an
 * unbounded/oversized token budget, because the generation length is what used
 * to make a single line take minutes on-device. The token budget is the
 * deterministic stand-in for that latency — the neural engine and its GGUF are
 * Android-only, so the JVM test drives the real prompt/validation code (and the
 * shipping `assets/glossary/fate.json`) with a stub engine that records the
 * budget it is asked to honour.
 */
class TranslationLatencyTest {

    private lateinit var glossary: GlossaryDocument

    @Before
    fun loadBundledGlossary() {
        val file = locateBundledGlossary()
        assumeTrue("No se encontró assets/glossary/fate.json en el árbol de fuentes", file != null)
        glossary = Json { ignoreUnknownKeys = true }.decodeFromString<GlossaryDocument>(file!!.readText())
    }

    // ---------------------------------------------------------------------
    // Funcional: OCR → diálogo → traducción con el glosario de Chaldea
    // ---------------------------------------------------------------------

    @Test
    fun translatesAWholeOcrDialogueBoxWithTheFateGlossary() = runBlocking {
        // A real FGO dialogue box: a name plus two wrapped lines, each returned
        // by the recognizer as several fragments that must be merged first.
        val fragments = listOf(
            TextRegion("マシュ", TextBounds(60, 470, 150, 500), 0.90f, "ja"),
            TextRegion("令呪を使い、", TextBounds(60, 600, 200, 630), 0.93f, "ja"),
            TextRegion("宝具を解放する。", TextBounds(210, 600, 360, 630), 0.91f, "ja"),
            TextRegion("アヴェンジャー、", TextBounds(60, 640, 210, 670), 0.92f, "ja"),
            TextRegion("エドモン・ダンテスだ。", TextBounds(220, 640, 400, 670), 0.90f, "ja"),
        )
        val blocks = DialogueBlockAssembler.assemble(fragments, imageWidth = 720, imageHeight = 1280)
        val engine = StubInferenceEngine { prompt -> respondToSource(prompt) }
        val pipeline = TranslationPipeline(engine, glossary)

        val translated = blocks.map { block ->
            val output = pipeline.translate(
                TranslationInput(
                    text = block.region.text,
                    eventProfile = FgoStoryProfile.PRISON_TOWER
                )
            )
            // Every line of the box must validate against the canon glossary.
            assertTrue("La traducción de '${block.region.text}' debe validar", output.validation.valid)
            assertTrue(output.translation.isNotBlank())
            output.translation
        }

        val joined = translated.joinToString("\n")
        // The Fate GO terminology survives the whole OCR→translate→dialog flow.
        assertTrue(joined.contains("Command Spell"))
        assertTrue(joined.contains("Noble Phantasm"))
        assertTrue(joined.contains("Avenger"))
        assertTrue(joined.contains("Edmond Dantès"))
    }

    @Test
    fun glossaryRejectsATranslationThatDropsMandatoryFateTerms() = runBlocking {
        val engine = StubInferenceEngine { "Usa tu hechizo y libera tu fantasma." }
        val output = TranslationPipeline(engine, glossary).translate(
            TranslationInput(text = "令呪を使い、宝具を解放する。")
        )
        assertFalse("Faltan términos obligatorios de Fate GO", output.validation.valid)
        assertTrue(output.validation.errors.any { it.contains("Command Spell") })
        assertTrue(output.validation.errors.any { it.contains("Noble Phantasm") })
    }

    @Test
    fun prisonTowerProfileForcesTheEdmondDantesFateTerms() = runBlocking {
        val engine = StubInferenceEngine { "Soy Avenger, Edmond Dantès." }
        TranslationPipeline(engine, glossary).translate(
            TranslationInput(
                text = "私はアヴェンジャー。",
                eventProfile = FgoStoryProfile.PRISON_TOWER
            )
        )
        val prompt = engine.prompts.single()
        // The event profile forces the Prison Tower glossary entries even when the
        // OCR line does not name them explicitly.
        assertTrue(prompt.contains("Edmond Dantès"))
        assertTrue(prompt.contains("Château d'If"))
        assertTrue(prompt.contains("Conde de Montecristo"))
        assertTrue(prompt.contains("Avenger"))
        assertTrue(prompt.contains("Prison Tower"))
    }

    // ---------------------------------------------------------------------
    // Latencia: presupuesto de tokens acotado y flujo sin retrasos ocultos
    // ---------------------------------------------------------------------

    @Test
    fun shortDialogueLineUsesABoundedBudgetInsteadOfTheLegacyDefault() = runBlocking {
        val source = "令呪を使い、宝具を解放する。"
        val engine = StubInferenceEngine { "Usa tu Command Spell y libera tu Noble Phantasm." }
        TranslationPipeline(engine, glossary).translate(TranslationInput(text = source))

        val budget = engine.budgets.single()
        // The pipeline must derive the budget from the source length, not fall
        // back to the old fixed 1024 tokens that made a short line run for ages.
        assertEquals(TranslationCore.outputTokenBudget(source), budget)
        assertTrue("El presupuesto por defecto nunca debe ser el 1024 heredado", budget < 1024)
        assertTrue(budget in 64..640)
    }

    @Test
    fun explicitBudgetIsStillRespectedForLargeBlocks() = runBlocking {
        val engine = StubInferenceEngine { "texto" }
        TranslationPipeline(engine, glossary).translate(
            TranslationInput(text = "a".repeat(4000), maxTokens = 512)
        )
        assertEquals(512, engine.budgets.single())
    }

    @Test
    fun wholeDialogueTranslationStaysWithinABoundedBudgetAndTime() = runBlocking {
        val fragments = listOf(
            TextRegion("マシュ", TextBounds(60, 470, 150, 500), 0.90f, "ja"),
            TextRegion("先輩、", TextBounds(60, 600, 180, 630), 0.93f, "ja"),
            TextRegion("行きましょう", TextBounds(200, 600, 300, 630), 0.91f, "ja"),
            TextRegion("ここから先へ", TextBounds(60, 640, 200, 670), 0.92f, "ja"),
            TextRegion("進むのですね", TextBounds(210, 640, 320, 670), 0.90f, "ja"),
        )
        val blocks = DialogueBlockAssembler.assemble(fragments, imageWidth = 720, imageHeight = 1280)
        val engine = StubInferenceEngine { "Senpai, sigamos adelante desde aquí." }
        val pipeline = TranslationPipeline(engine, glossary)

        val startedAt = System.currentTimeMillis()
        blocks.forEach { block ->
            pipeline.translate(TranslationInput(text = block.region.text))
        }
        val elapsed = System.currentTimeMillis() - startedAt

        // No single line may request more than the hard cap, and the full box
        // must finish well within a momentary pause (the stub sleeps an amount
        // proportional to the budget it was given).
        assertTrue("Ningún bloque debe superar el techo de 640 tokens", engine.budgets.all { it <= 640 })
        assertTrue(
            "La caja completa tardó ${elapsed} ms, demasiado para una sola pantalla",
            elapsed < 3_000
        )
    }

    private fun respondToSource(prompt: String): String = buildString {
        // El glosario canónico exige conservar el nombre Mash cuando el OCR
        // reconoce マシュ, así que el doble de prueba debe producir la grafía
        // oficial; de lo contrario la validación marcaría terminología ausente.
        if ("マシュ" in prompt) append("Mash. ")
        if ("令呪" in prompt) append("Usa tu Command Spell y ")
        if ("宝具" in prompt) append("libera tu Noble Phantasm. ")
        if ("エドモン" in prompt || "アヴェンジャー" in prompt) append("Soy Avenger, Edmond Dantès.")
        if (isBlank()) append("Senpai, sigamos adelante desde aquí.")
    }.trim()

    /**
     * Records the token budget the pipeline asks for and simulates generation
     * cost proportional to it, so the wall-clock bound is meaningful without the
     * real (minutes-long) native engine.
     */
    private class StubInferenceEngine(
        private val responder: (String) -> String
    ) : InferenceEngine {
        val prompts = mutableListOf<String>()
        val budgets = mutableListOf<Int>()

        override suspend fun loadModel(modelFile: File) = Unit

        override suspend fun translate(prompt: String, maxTokens: Int): String {
            prompts += prompt
            budgets += maxTokens
            delay(maxTokens / 16L)
            return responder(prompt)
        }

        override suspend fun cancel() = Unit
        override suspend fun unloadModel() = Unit
        override fun runtimeInfo() = RuntimeInfo("stub", true)
    }

    private fun locateBundledGlossary(): File? {
        val relative = "app/src/main/assets/glossary/fate.json"
        val direct = listOf(
            File("src/main/assets/glossary/fate.json"),
            File(relative),
        ).firstOrNull { it.isFile }
        if (direct != null) return direct

        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            val candidate = dir?.let { File(it, relative) }
            if (candidate != null && candidate.isFile) return candidate
            dir = dir?.parentFile
        }
        return null
    }
}
