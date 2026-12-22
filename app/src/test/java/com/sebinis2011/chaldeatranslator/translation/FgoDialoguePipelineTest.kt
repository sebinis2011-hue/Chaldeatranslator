package com.sebinis2011.chaldeatranslator.translation

import com.sebinis2011.chaldeatranslator.ocr.DialogueBlockAssembler
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * End-to-end regression tests for the FGO screen-translation flow.
 *
 * They join the two deterministic halves that used to disagree in the field:
 *  - OCR post-processing ([DialogueBlockAssembler]) must rebuild the *whole*
 *    dialogue box from the small fragments the recognizer returns, and
 *  - glossary/prompt handling ([TranslationCore]) must enforce the canon FGO
 *    terminology in the Spanish (es-419) output.
 *
 * The fixtures are representative Japanese and English FGO dialogue lines with
 * realistic box geometry, not screenshots: the neural OCR engine and its model
 * files are Android-only and are downloaded at runtime, so frame-level OCR is
 * covered by the on-device overlay, while the parts below run in CI.
 *
 * The glossary is the real file the app ships (`assets/glossary/fate.json`) so
 * the assertions track the shipping terminology instead of a hand-written stub.
 */
class FgoDialoguePipelineTest {

    private lateinit var glossary: GlossaryDocument

    @Before
    fun loadBundledGlossary() {
        val file = locateBundledGlossary()
        assumeTrue("No se encontró assets/glossary/fate.json en el árbol de fuentes", file != null)
        glossary = Json { ignoreUnknownKeys = true }.decodeFromString<GlossaryDocument>(file!!.readText())
    }

    @Test
    fun bundledGlossaryIsTheShippingFateGlossary() {
        assertTrue(glossary.metadata.name.contains("Fate"))
        assertTrue("El glosario real debe tener muchos términos", glossary.terms.size >= 100)
        assertTrue(glossary.terms.any { it.id == "command_spell" })
        assertTrue(glossary.terms.any { it.id == "noble_phantasm" })
    }

    @Test
    fun rebuildsTheWholeJapaneseDialogueBoxFromFragments() {
        // FGO dialogue box: a separate speaker name plus two wrapped text lines,
        // each returned by the recognizer as two fragments.
        val fragments = listOf(
            TextRegion("マシュ", TextBounds(60, 470, 150, 500), 0.90f, "ja"),
            TextRegion("先輩、", TextBounds(60, 600, 180, 630), 0.93f, "ja"),
            TextRegion("行きましょう", TextBounds(200, 600, 300, 630), 0.91f, "ja"),
            TextRegion("ここから先へ", TextBounds(60, 640, 200, 670), 0.92f, "ja"),
            TextRegion("進むのですね", TextBounds(210, 640, 320, 670), 0.90f, "ja"),
        )

        val blocks = DialogueBlockAssembler.assemble(fragments, imageWidth = 720, imageHeight = 1280)

        // One block for the name, one merged block for the *entire* dialogue:
        // that single merged block is what prevents "only part of the dialogue".
        assertEquals(2, blocks.size)
        val dialogue = blocks.first { it.region.text.contains("先輩") }
        assertEquals("先輩、行きましょう\nここから先へ進むのですね", dialogue.region.text)
        assertEquals(4, dialogue.sourceRegions)
    }

    @Test
    fun rebuildsAnEnglishDialogueLineFromFragments() {
        val fragments = listOf(
            TextRegion("Use your", TextBounds(60, 600, 180, 630), 0.95f, "en"),
            TextRegion("Command Spell now.", TextBounds(190, 600, 420, 630), 0.95f, "en"),
        )
        val blocks = DialogueBlockAssembler.assemble(fragments, imageWidth = 720, imageHeight = 1280)
        assertEquals("Use your Command Spell now.", blocks.single().region.text)
    }

    @Test
    fun japaneseLineForcesTheCanonGlossaryTermsInThePrompt() {
        val prompt = TranslationCore.buildPrompt("令呪を使い、宝具を解放する。", glossary)
        assertTrue(prompt.contains("Terminología obligatoria"))
        assertTrue(prompt.contains("Command Spell"))
        assertTrue(prompt.contains("Noble Phantasm"))
    }

    @Test
    fun englishLineForcesTheSameCanonGlossaryTermsInThePrompt() {
        val prompt = TranslationCore.buildPrompt(
            "Use your Command Spell and unleash your Noble Phantasm.",
            glossary
        )
        assertTrue(prompt.contains("Command Spell"))
        assertTrue(prompt.contains("Noble Phantasm"))
    }

    @Test
    fun japaneseAndEnglishLinesAgreeOnTheMandatoryTerminology() {
        val jp = TranslationCore.buildPrompt("令呪を使い、宝具を解放する。", glossary)
        val en = TranslationCore.buildPrompt(
            "Use your Command Spell and unleash your Noble Phantasm.",
            glossary
        )
        // Same meaning in both languages must yield the same fixed targets.
        listOf("Command Spell", "Noble Phantasm").forEach { target ->
            assertTrue("JP debe fijar $target", jp.contains(target))
            assertTrue("EN debe fijar $target", en.contains(target))
        }
    }

    @Test
    fun validatorRejectsSpanishThatDropsTheGlossaryAndAcceptsTheTranslation() {
        // A translation that ignores the fixed terminology is reported.
        val rejected = TranslationCore.validate(
            source = "令呪を使う。",
            translation = "Usa tu hechizo.",
            glossary = glossary
        )
        assertFalse(rejected.valid)
        assertTrue(rejected.errors.any { it.contains("Command Spell") })

        // Keeping the canon target (the "glossary replacement") validates.
        val accepted = TranslationCore.validate(
            source = "令呪を使う。",
            translation = "Usa tu Command Spell.",
            glossary = glossary
        )
        assertTrue(accepted.valid)
    }

    @Test
    fun promptTargetsLatinAmericanSpanishForAnAssembledJapaneseBlock() {
        val fragments = listOf(
            TextRegion("令呪を", TextBounds(60, 600, 160, 630), 0.9f, "ja"),
            TextRegion("使います", TextBounds(170, 600, 300, 630), 0.9f, "ja"),
        )
        val dialogue = DialogueBlockAssembler.assemble(fragments, 720, 1280).single().region.text
        val prompt = TranslationCore.buildPrompt(dialogue, glossary)
        assertTrue(dialogue.contains("令呪"))
        assertTrue(prompt.contains("español latino"))
        assertTrue(prompt.contains("Command Spell"))
    }

    private fun locateBundledGlossary(): File? {
        val relative = "app/src/main/assets/glossary/fate.json"
        val direct = listOf(
            File("src/main/assets/glossary/fate.json"),
            File(relative),
        ).firstOrNull { it.isFile }
        if (direct != null) return direct

        var dir: File? = File(System.getProperty("user.dir"))
        repeat(6) {
            val candidate = dir?.let { File(it, relative) }
            if (candidate != null && candidate.isFile) return candidate
            dir = dir?.parentFile
        }
        return null
    }
}
