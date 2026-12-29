package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlossarySyncTest {
    private val jp = """
        [
          {"id":100100,"collectionNo":2,"name":"アルトリア・ペンドラゴン"},
          {"id":100500,"collectionNo":45,"name":"マーリン"}
        ]
    """.trimIndent()

    private val na = """
        [
          {"id":100100,"collectionNo":2,"name":"Altria Pendragon"},
          {"id":100500,"collectionNo":45,"name":"Merlin"}
        ]
    """.trimIndent()

    @Test
    fun pairsJapaneseAndEnglishNamesByIdForEveryServant() {
        val terms = GlossarySync.servantTermsFromExports(jp, na)
        assertEquals(2, terms.size)
        val merlin = terms.first { it.id == "servant_100500" }
        assertEquals(listOf("マーリン"), merlin.source)
        assertEquals("Merlin", merlin.target)
        assertEquals("fixed", merlin.mode)
    }

    @Test
    fun skipsEntriesThatHaveNoCounterpartInTheOtherRegion() {
        val jpWithExtra = """
            [
              {"id":100500,"collectionNo":45,"name":"マーリン"},
              {"id":999999,"collectionNo":999,"name":"テスト"}
            ]
        """.trimIndent()
        val terms = GlossarySync.servantTermsFromExports(jpWithExtra, na)
        assertEquals(1, terms.size)
        assertEquals("servant_100500", terms.first().id)
    }

    @Test
    fun returnsEmptyForInvalidJson() {
        assertTrue(GlossarySync.servantTermsFromExports("no-json", na).isEmpty())
    }

    @Test
    fun counterpartUrlReplacesTheRegionCaseInsensitively() {
        assertEquals(
            "https://api.atlasacademy.io/export/NA/basic_servant.json",
            GlossarySync.counterpartUrl("https://api.atlasacademy.io/export/JP/basic_servant.json", "JP", "NA")
        )
        // Una URL pegada en minúsculas ya no se devuelve idéntica (antes las
        // dos regiones descargadas eran la misma y no se añadía ningún término).
        assertEquals(
            "https://api.atlasacademy.io/export/NA/basic_servant.json",
            GlossarySync.counterpartUrl("https://api.atlasacademy.io/export/jp/basic_servant.json", "JP", "NA")
        )
    }

    @Test
    fun counterpartUrlKeepsTheRestOfTheUrlIntact() {
        assertEquals(
            "https://api.atlasacademy.io/export/JP/basic_equip.json?lang=en",
            GlossarySync.counterpartUrl("https://api.atlasacademy.io/export/NA/basic_equip.json?lang=en", "NA", "JP")
        )
    }
}
