package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the Atlas Academy name index and its integration with the
 * translation prompt and validator (all pure Kotlin, no Android).
 */
class AtlasNamesTest {
    private val entries = listOf(
        AtlasNameEntry(
            id = "svt-1", type = "servant",
            en = "Mash Kyrielight", ja = "マシュ・キリエライト",
        ),
        AtlasNameEntry(id = "svt-4", type = "servant", en = "Mash"),
        AtlasNameEntry(id = "svt-2", type = "servant", en = "Emiya", ja = "エミヤ"),
        AtlasNameEntry(id = "ce-1", type = "ce", en = "Gem"),
        AtlasNameEntry(id = "ce-2", type = "ce", en = "Tenacity"),
        AtlasNameEntry(
            id = "war-100", type = "chapter", en = "Singularity F", ja = "特異点F",
            part = "1.0",
            alt = listOf("Flame Contaminated City: Fuyuki", "炎上汚染都市 冬木"),
        ),
        AtlasNameEntry(id = "svt-3", type = "servant", ja = "両儀式"),
    )
    private val index = AtlasNamesIndex.from(entries)

    @Test
    fun `same display name keeps distinct Atlas entry types`() {
        val duplicate = AtlasNamesIndex.from(
            listOf(
                AtlasNameEntry(id = "servant-duplicate", type = "servant", en = "Avalonian"),
                AtlasNameEntry(id = "skill-duplicate", type = "skill", en = "Avalonian"),
            )
        )
        val matches = duplicate.find("Avalonian")
        assertEquals(setOf("servant", "skill"), matches.map { it.entry.type }.toSet())
        assertEquals(2, matches.map { it.entry.id }.distinct().size)
    }

    @Test
    fun `matches latin names on word boundaries`() {
        val matches = index.find("Emiya fights for Chaldea")
        assertTrue(matches.any { it.display == "Emiya" })
    }

    @Test
    fun `does not match latin names inside longer words`() {
        assertTrue(index.find("The Emiyas gather").isEmpty())
    }

    @Test
    fun `prefers longest matches first and applies the limit`() {
        val matches = index.find("Mash Kyrielight guards the team", limit = 1)
        assertEquals(listOf("Mash Kyrielight"), matches.map { it.display })
    }

    @Test
    fun `matches japanese names by containment`() {
        val matches = index.find("両儀式が現れた")
        assertEquals(listOf("両儀式"), matches.map { it.display })
    }

    @Test
    fun `skips short single-word names of noisy types`() {
        // "Gem" is a craft essence (noisy type) shorter than 8 characters.
        assertTrue(index.find("A shiny gem falls").none { it.display == "Gem" })
        // Single-word servant names of 3+ characters are still matched.
        assertTrue(index.find("Mash blocks the attack").any { it.display == "Mash" })
        // Long single-word craft essence names are matched.
        assertTrue(index.find("Pure Tenacity").any { it.display == "Tenacity" })
    }

    @Test
    fun `matches chapter aliases`() {
        val matches = index.find("Flame Contaminated City: Fuyuki")
        assertTrue(matches.any { it.display == "Singularity F" })
        assertTrue(index.find("炎上汚染都市 冬木").any { it.display == "Singularity F" })
    }

    @Test
    fun `japanese only entries display the japanese name`() {
        val matches = index.find("両儀式")
        assertEquals(listOf("両儀式"), matches.map { it.display })
    }

    @Test
    fun `normalizes full width latin characters`() {
        assertTrue(index.find("ＥＭＩＹＡ参上").any { it.display == "Emiya" })
    }

    @Test
    fun `deduplicates aliases pointing at the same display`() {
        // The English and the Japanese alias of Emiya both appear: one match.
        val matches = index.find("エミヤと Emiya が並ぶ")
        assertEquals(1, matches.count { it.display == "Emiya" })
    }

    @Test
    fun `keeps the arc part on matched entries`() {
        val matches = index.find("Singularity F: the fire")
        assertEquals("1.0", matches.first { it.display == "Singularity F" }.entry.part)
    }

    @Test
    fun `empty database returns no matches`() {
        assertTrue(AtlasNamesIndex.from(emptyList()).find("Mash Kyrielight").isEmpty())
    }

    @Test
    fun `buildPrompt injects canonical proper nouns`() {
        val glossary = GlossaryDocument()
        val prompt = TranslationCore.buildPrompt(
            text = "Mash Kyrielight ataca",
            glossary = glossary,
            properNouns = listOf("Mash Kyrielight"),
        )
        assertTrue(prompt.contains("Nombres propios de Servants de Fate/Grand Order: Mash Kyrielight"))
        assertTrue(prompt.contains("no los traduzcas ni los alteres"))
    }

    @Test
    fun `Atlas references follow the community convention`() {
        val prompt = TranslationCore.buildPrompt(
            text = "忠誠の誓いを使う",
            glossary = GlossaryDocument(),
            atlasReferences = listOf(
                "tipo=skill; japonés=忠誠の誓い; inglés oficial=Faithful Promise"
            )
        )
        assertTrue(prompt.contains("japonés=忠誠の誓い"))
        assertTrue(prompt.contains("inglés oficial=Faithful Promise"))
        // Convención de la comunidad FGO hispana: los rótulos del juego se
        // conservan en inglés y solo se traducen capítulos y términos comunes.
        assertTrue(prompt.contains("Convención de la comunidad FGO hispana"))
        assertFalse(prompt.contains("Conserva exactamente estas formas"))
    }

    @Test
    fun `buildPrompt without proper nouns keeps the previous shape`() {
        val prompt = TranslationCore.buildPrompt(
            text = "Hola",
            glossary = GlossaryDocument(),
            properNouns = emptyList(),
        )
        assertFalse(prompt.contains("Nombres propios de Servants de Fate/Grand Order"))
    }

    @Test
    fun `validate warns when a canonical name is missing`() {
        val glossary = GlossaryDocument()
        val result = TranslationCore.validate(
            source = "Mash Kyrielight attacks",
            translation = "Mash ataca",
            glossary = glossary,
            properNouns = listOf("Mash Kyrielight"),
        )
        val nameWarnings = result.warnings.filter { it.contains("Nombre propio") }
        assertEquals(1, nameWarnings.size)
        assertTrue(nameWarnings.single().contains("Mash Kyrielight"))
    }

    @Test
    fun `validate accepts translations that keep canonical names`() {
        val glossary = GlossaryDocument()
        val result = TranslationCore.validate(
            source = "Mash Kyrielight attacks",
            translation = "Mash Kyrielight ataca",
            glossary = glossary,
            properNouns = listOf("Mash Kyrielight"),
        )
        assertTrue(result.warnings.none { it.contains("Nombre propio") })
    }

    @Test
    fun `validate ignores short canonical names`() {
        val glossary = GlossaryDocument()
        val result = TranslationCore.validate(
            source = "Mash attacks",
            translation = "Ella ataca",
            glossary = glossary,
            properNouns = listOf("Mash"),
        )
        assertTrue(result.warnings.none { it.contains("Nombre propio") })
    }
}
