package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La fusión del glosario canon con los módulos (Atlas Academy y siguientes)
 * no debe duplicar ids ni fuentes, y el canon siempre tiene prioridad. Es la
 * misma regla que UserGlossary.loadMerged aplica sobre los términos del
 * usuario, y aquí se prueba sin dependencias de Android.
 */
class GlossaryLoaderMergeTest {

    private fun term(id: String, source: List<String>, target: String, mode: String = "fixed") =
        GlossaryTerm(id = id, source = source, target = target, mode = mode)

    @Test
    fun appendsModuleTermsThatTheCanonDoesNotCover() {
        val base = GlossaryDocument(
            terms = listOf(term("mash", listOf("マシュ"), "Mash", "preserve"))
        )
        val module = GlossaryDocument(
            terms = listOf(term("atlas_servant_100500", listOf("マーリン"), "Merlin"))
        )
        val merged = GlossaryLoader.merge(base, listOf(module))
        assertEquals(2, merged.terms.size)
        assertEquals("Merlin", merged.terms.last().target)
    }

    @Test
    fun neverOverridesTheCanonicalGlossary() {
        val base = GlossaryDocument(
            terms = listOf(term("mash", listOf("マシュ"), "Mash", "preserve"))
        )
        val module = GlossaryDocument(
            terms = listOf(
                // Mismo id: el término del módulo se descarta.
                term("mash", listOf("other"), "Other"),
                // Misma fuente: también se descarta para no duplicar la regla.
                term("atlas_mash", listOf("マシュ"), "Mash"),
            )
        )
        val merged = GlossaryLoader.merge(base, listOf(module))
        assertEquals(1, merged.terms.size)
        assertEquals("mash", merged.terms.single().id)
    }

    @Test
    fun deduplicatesWithinAndAcrossModules() {
        val first = GlossaryDocument(terms = listOf(term("a", listOf("セイバー"), "Saber")))
        val second = GlossaryDocument(
            terms = listOf(term("a", listOf("dup"), "dup"), term("b", listOf("ランサー"), "Lancer"))
        )
        val merged = GlossaryLoader.merge(GlossaryDocument(), listOf(first, second))
        assertEquals(listOf("a", "b"), merged.terms.map { it.id })
    }

    @Test
    fun dropsBlankTermsAndReturnsBaseUntouchedWithoutExtras() {
        val base = GlossaryDocument(terms = listOf(term("mash", listOf("マシュ"), "Mash")))
        val module = GlossaryDocument(
            terms = listOf(term("", listOf("x"), "sin id"), term("ok", listOf(), ""), term("c", listOf("アーチャー"), "Archer"))
        )
        val merged = GlossaryLoader.merge(base, listOf(module))
        assertEquals(2, merged.terms.size)
        assertTrue(merged.terms.any { it.id == "c" })
    }

    @Test
    fun emptyModulesReturnTheBaseDocument() {
        val base = GlossaryDocument(terms = listOf(term("mash", listOf("マシュ"), "Mash")))
        assertTrue(GlossaryLoader.merge(base, emptyList()) === base)
    }
}
