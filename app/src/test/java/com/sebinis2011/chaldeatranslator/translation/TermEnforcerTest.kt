package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermEnforcerTest {
    private val glossary = GlossaryDocument(
        terms = listOf(
            GlossaryTerm("noble_phantasm", listOf("Noble Phantasm", "宝具"), "Noble Phantasm", "fixed"),
            GlossaryTerm("servant", listOf("Servant"), "Servant", "preserve"),
            GlossaryTerm("master", listOf("Master"), "Master", "preserve"),
            GlossaryTerm("holy_grail_war", listOf("聖杯戦争", "Holy Grail War"), "Guerra del Santo Grial", "fixed"),
        ),
    )

    @Test
    fun protectDropsTheAtlasClassSuffix() {
        val nero = AtlasNamesIndex.from(
            listOf(AtlasNameEntry(id = "svt", type = "servant", ja = "ネロ", en = "Nero Claudius (Caster)"))
        )
        val out = TermEnforcer.protect("ネロ", glossary, nero.find("ネロ"))
        assertEquals("Nero Claudius", out)
    }

    @Test
    fun protectSwapsJapaneseTermsForCanonicalLatin() {
        val out = TermEnforcer.protect("サーヴァントは、宝具を解放する。", glossary, emptyList())
        assertTrue(out, out.contains("Servant"))
        assertTrue(out, out.contains("Noble Phantasm"))
        assertFalse(out.contains("宝具"))
    }

    @Test
    fun protectLeavesSpanishTargetsAlone() {
        val out = TermEnforcer.protect("聖杯戦争が始まる", glossary, emptyList())
        assertEquals("聖杯戦争が始まる", out)
    }

    @Test
    fun protectUsesAtlasNamesButNotInsideLongerKatakanaWords() {
        val van = AtlasNameMatch(AtlasNameEntry(id = "x", type = "servant", en = "Van", ja = "ヴァン"), "Van")
        assertEquals("サーヴァントが戦う", TermEnforcer.protect("サーヴァントが戦う", GlossaryDocument(), listOf(van)))
        assertTrue(TermEnforcer.protect("ヴァンは笑った", GlossaryDocument(), listOf(van)).startsWith("Van"))
    }

    @Test
    fun protectDoesNotFreezeJapaneseSkillNamesIntoEnglish() {
        val skill = AtlasNameMatch(
            AtlasNameEntry(id = "skill-1", type = "skill", en = "Magic Resistance", ja = "対魔力"),
            "Magic Resistance",
        )
        val source = "対魔力を発動する"
        assertEquals(source, TermEnforcer.protect(source, GlossaryDocument(), listOf(skill)))
    }

    @Test
    fun protectRepairsJapanesePhrasesFromLiveSimulationCases() {
        val first = TermEnforcer.protect(
            "カルデアのマスターはレイシフトする",
            GlossaryDocument(),
            emptyList(),
        )
        assertTrue(first, first.contains("Master de Chaldea"))

        val second = TermEnforcer.protect(
            "宝具を解放する",
            glossary,
            emptyList(),
        )
        assertTrue(second, second.contains("uses their Noble Phantasm"))
        assertFalse(second.contains("宝具"))
    }

    @Test
    fun enforceFixesCaseOfFixedTerms() {
        assertEquals(
            "Master, el Servant está lista.",
            TermEnforcer.enforce("MASTER, el SERVANT está lista.", "Master, the Servant is ready.", glossary),
        )
    }

    @Test
    fun enforceReplacesKnownSpanishMistranslations() {
        val out = TermEnforcer.enforce(
            "Los servientes liberan su noble fantasma.", "サーヴァントは宝具を解放する。", glossary,
        )
        assertEquals("Los Servants liberan su Noble Phantasm.", out)
    }

    @Test
    fun enforceDoesNotTouchTextWhenTermIsNotInTheSource() {
        val text = "El maestro de la espada llegó."
        assertEquals(text, TermEnforcer.enforce(text, "剣士が来た。", glossary))
    }

    @Test
    fun enforceReplacesJapaneseLeftoverByTarget() {
        assertEquals(
            "Libera su Noble Phantasm.",
            TermEnforcer.enforce("Libera su 宝具.", "宝具を解放する。", glossary),
        )
    }
}
