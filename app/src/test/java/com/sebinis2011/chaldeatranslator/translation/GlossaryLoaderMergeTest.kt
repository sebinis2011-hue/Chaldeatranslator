package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlossaryLoaderMergeTest {
    private val base = GlossaryDocument(
        terms = listOf(
            GlossaryTerm("master", listOf("Master"), "Master", "preserve"),
            GlossaryTerm("command_spell", listOf("Command Spell", "令呪"), "Command Spell", "fixed")
        )
    )

    @Test fun addsNewModuleTerms() {
        val module = GlossaryDocument(
            terms = listOf(
                GlossaryTerm("atlas_servant_1", listOf("アルトリア"), "Altria Pendragon", "preserve")
            )
        )
        val merged = GlossaryLoader.merge(base, listOf(module))
        assertEquals(3, merged.terms.size)
        assertTrue(merged.terms.any { it.id == "atlas_servant_1" })
    }

    @Test fun canonicalTermWinsOnSameSource() {
        val module = GlossaryDocument(
            terms = listOf(
                GlossaryTerm("atlas_dup", listOf("Master"), "Amo", "preserve")
            )
        )
        val merged = GlossaryLoader.merge(base, listOf(module))
        assertEquals(2, merged.terms.size)
        assertEquals("Master", merged.terms.first { it.id == "master" }.target)
    }

    @Test fun canonicalTermWinsOnSameId() {
        val module = GlossaryDocument(
            terms = listOf(
                GlossaryTerm("master", listOf("Amo"), "Amo", "preserve")
            )
        )
        val merged = GlossaryLoader.merge(base, listOf(module))
        assertEquals(2, merged.terms.size)
    }

    @Test fun skipsBlankTargets() {
        val module = GlossaryDocument(
            terms = listOf(GlossaryTerm("bad", listOf("X"), " ", "preserve"))
        )
        assertEquals(2, GlossaryLoader.merge(base, listOf(module)).terms.size)
    }
}
