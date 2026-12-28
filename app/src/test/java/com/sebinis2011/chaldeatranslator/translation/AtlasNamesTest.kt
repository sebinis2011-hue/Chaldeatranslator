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
    fun `duplicate display names preserve distinct Atlas entry types`() {
        val duplicateIndex = AtlasNamesIndex.from(
            listOf(
                AtlasNameEntry(id = "svt-merlin", type = "servant", en = "Merlin"),
                AtlasNameEntry(id = "skill-merlin", type = "skill", en = "Merlin"),
            )
        )
        val matches = duplicateIndex.find("Merlin")
        assertEquals(setOf("servant", "skill"), matches.map { it.entry.type }.toSet())
        assertEquals(2, matches.map { it.entry.id }.distinct().size)
    }

    @Test
    fun `enemy spot and quest names are excluded from runtime matching`() {
        val restricted = AtlasNamesIndex.from(
            listOf(
                AtlasNameEntry(id = "enemy-1", type = "enemy", en = "Final Enemy"),
                AtlasNameEntry(id = "spot-1", type = "spot", en = "Hidden Spot"),
                AtlasNameEntry(id = "quest-1", type = "quest", en = "Secret Quest"),
            )
        )
        assertTrue(restricted.find("Final Enemy").isEmpty())
        assertTrue(restricted.find("Hidden Spot").isEmpty())
        assertTrue(restricted.find("Secret Quest").isEmpty())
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
    fun `short japanese names of noisy types do not match ordinary words`() {
        val index = AtlasNamesIndex.from(
            listOf(
                AtlasNameEntry(id = "skill-1", type = "skill", en = "Concentration", ja = "集中"),
                AtlasNameEntry(id = "np-1", type = "noble_phantasm", en = "Excalibur", ja = "約束された勝利の剣"),
            ),
        )
        assertTrue(index.find("彼は集中して戦った。").isEmpty())
        assertEquals(listOf("Excalibur"), index.find("約束された勝利の剣を放つ").map { it.display })
    }

    @Test
    fun `noisy entries without english are not indexed`() {
        val index = AtlasNamesIndex.from(
            listOf(AtlasNameEntry(id = "quest-1", type = "quest", ja = "冬木の聖杯戦争")),
        )
        assertTrue(index.find("冬木の聖杯戦争が始まる").isEmpty())
    }

    @Test
    fun `one canonical name when several noisy entries share a japanese name`() {
        val index = AtlasNamesIndex.from(
            listOf(
                AtlasNameEntry(id = "np-2", type = "noble_phantasm", en = "Excalibur Morgan", ja = "約束された勝利の剣"),
                AtlasNameEntry(id = "np-1", type = "noble_phantasm", en = "Excalibur", ja = "約束された勝利の剣"),
            ),
        )
        assertEquals(listOf("Excalibur"), index.find("約束された勝利の剣を放った").map { it.display })
    }

    @Test
    fun `given name alone maps to the english given name`() {
        val index = AtlasNamesIndex.from(
            listOf(
                AtlasNameEntry(id = "svt-5", type = "servant", en = "Artoria Pendragon", ja = "アルトリア・ペンドラゴン"),
                AtlasNameEntry(id = "svt-6", type = "servant", en = "Nero Claudius", ja = "ネロ・クラウディウス"),
            ),
        )
        assertEquals(listOf("Artoria"), index.find("アルトリアは剣を抜いた").map { it.display })
        // "ネロ" has only two characters: too ambiguous to alias.
        assertTrue(index.find("ネロは笑った").isEmpty())
        assertEquals(listOf("Artoria Pendragon"), index.find("アルトリア・ペンドラゴン").map { it.display }.take(1))
    }

    @Test
    fun `given name alias does not match inside a longer katakana word`() {
        val index = AtlasNamesIndex.from(
            listOf(AtlasNameEntry(id = "svt-7", type = "servant", en = "Van Gogh", ja = "ヴァン・ゴッホ")),
        )
        assertTrue(index.find("聖杯戦争に召喚されたサーヴァントは戦う").isEmpty())
        assertEquals(listOf("Van"), index.find("ヴァンは絵を描いた").map { it.display })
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
        assertTrue(prompt.contains("Nombres propios de Fate/Grand Order: Mash Kyrielight"))
        assertTrue(prompt.contains("no los traduzcas ni los alteres"))
    }

    @Test
    fun `buildPrompt without proper nouns keeps the previous shape`() {
        val prompt = TranslationCore.buildPrompt(
            text = "Hola",
            glossary = GlossaryDocument(),
            properNouns = emptyList(),
        )
        assertFalse(prompt.contains("Nombres propios de Fate/Grand Order"))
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
