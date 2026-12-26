package com.sebinis2011.chaldeatranslator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrBatchMarkersTest {
    @Test
    fun `parses each marked segment keeping its id`() {
        val output = """
            [[OCR_000]] Santuario de Fuyuki
            [[OCR_001]] Gremio de Chaldea
        """.trimIndent()

        assertEquals(
            mapOf(0 to "Santuario de Fuyuki", 1 to "Gremio de Chaldea"),
            parseMarkedTranslations(output),
        )
    }

    @Test
    fun `wraps continuation lines into the current segment`() {
        val output = """
            [[OCR_000]] El Santo Grial
            concede un deseo
            [[OCR_001]] Fin
        """.trimIndent()

        assertEquals(
            mapOf(0 to "El Santo Grial concede un deseo", 1 to "Fin"),
            parseMarkedTranslations(output),
        )
    }

    @Test
    fun `strips code fences around the batch`() {
        val output = """
            ```
            [[OCR_000]] Uno
            ```
        """.trimIndent()

        assertEquals(mapOf(0 to "Uno"), parseMarkedTranslations(output))
    }

    @Test
    fun `overwrites repeated markers with the latest value`() {
        val output = """
            [[OCR_000]] Valor provisional
            [[OCR_000]] Valor corregido
        """.trimIndent()

        assertEquals(mapOf(0 to "Valor corregido"), parseMarkedTranslations(output))
    }

    @Test
    fun `ignores prose before the first marker`() {
        val output = """
            La traducción solicitada es:
            [[OCR_007]] Hola
        """.trimIndent()

        assertEquals(mapOf(7 to "Hola"), parseMarkedTranslations(output))
    }

    @Test
    fun `drops blank and whitespace-only segments`() {
        val output = """
            [[OCR_000]]
            [[OCR_001]]
            [[OCR_002]] Real
        """.trimIndent()

        assertEquals(mapOf(2 to "Real"), parseMarkedTranslations(output))
    }

    @Test
    fun `keeps zero padded ids up to three digits`() {
        val output = "[[OCR_100]] Último segmento"

        assertEquals(mapOf(100 to "Último segmento"), parseMarkedTranslations(output))
    }

    @Test
    fun `accepts labels with one to four digits and mixed case`() {
        val output = """
            [[ocr_2]] Dos
            [[OCR_1000]] Mil
        """.trimIndent()

        assertEquals(mapOf(2 to "Dos", 1000 to "Mil"), parseMarkedTranslations(output))
    }

    @Test
    fun `malformed label never leaks into the previous segment`() {
        val output = """
            [[OCR_000]] Hola
            [[OCR_001 Mundo
            [[OCR_002]] Bien
        """.trimIndent()

        assertEquals(mapOf(0 to "Hola", 2 to "Bien"), parseMarkedTranslations(output))
    }

    @Test
    fun `truncated closing brackets drop the segment instead of misattributing it`() {
        val output = """
            [[OCR_000]] Hola
            [[OCR_001] Mundo
        """.trimIndent()

        assertEquals(mapOf(0 to "Hola"), parseMarkedTranslations(output))
    }

    @Test
    fun `returns empty when the output has no markers`() {
        assertTrue(parseMarkedTranslations("respuesta sin etiquetas").isEmpty())
        assertTrue(parseMarkedTranslations("").isEmpty())
    }
}
