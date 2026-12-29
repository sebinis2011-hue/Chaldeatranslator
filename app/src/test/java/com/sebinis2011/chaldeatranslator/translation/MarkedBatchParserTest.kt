package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkedBatchParserTest {

    private val expected = listOf(0, 1, 2)

    @Test
    fun parsesWellFormedSegmentsInOrder() {
        val output = """
            [[OCR_000]] Hola, Master.
            [[OCR_001]] ¡Usa tu Command Spell!
            [[OCR_002]] Mash, adelante.
        """.trimIndent()
        val parsed = MarkedBatchParser.parse(output, expected)
        assertEquals(3, parsed.size)
        assertEquals("Hola, Master.", parsed[0])
        assertEquals("¡Usa tu Command Spell!", parsed[1])
        assertEquals("Mash, adelante.", parsed[2])
    }

    @Test
    fun parsesSegmentsWhoseTranslationContinuesOnTheNextLine() {
        val output = """
            [[OCR_000]]
            El Conde de Montecristo observa la torre
            [[OCR_001]] Château d'If.
        """.trimIndent()
        val parsed = MarkedBatchParser.parse(output, expected.take(2))
        assertEquals(2, parsed.size)
        assertEquals("El Conde de Montecristo observa la torre", parsed[0])
        assertEquals("Château d'If.", parsed[1])
    }

    @Test
    fun toleratesCodeFencesAndOptionalColonAfterMarker() {
        val output = """
            ```
            [[OCR_000]]: Primera línea.
            [[OCR_001]] Segunda línea.
            ```
        """.trimIndent()
        val parsed = MarkedBatchParser.parse(output, expected.take(2))
        assertEquals("Primera línea.", parsed[0])
        assertEquals("Segunda línea.", parsed[1])
    }

    @Test
    fun acceptsMarkersInAnyOrderButKeysByIndex() {
        val output = """
            [[OCR_002]] Tercera.
            [[OCR_000]] Primera.
            [[OCR_001]] Segunda.
        """.trimIndent()
        val parsed = MarkedBatchParser.parse(output, expected)
        assertEquals("Primera.", parsed[0])
        assertEquals("Segunda.", parsed[1])
        assertEquals("Tercera.", parsed[2])
    }

    @Test
    fun rejectsOutputMissingOneMarkerInsteadOfShiftingTranslations() {
        // Falta [[OCR_001]]: si se aceptara tal cual, la traducción del
        // segmento 1 acabaría mostrándose sobre el bloque 1 con el texto del 2.
        val output = """
            [[OCR_000]] Primera.
            [[OCR_002]] Tercera.
        """.trimIndent()
        assertTrue(MarkedBatchParser.parse(output, expected).isEmpty())
    }

    @Test
    fun rejectsOutputWithDuplicatedMarker() {
        val output = """
            [[OCR_000]] Primera.
            [[OCR_001]] Segunda.
            [[OCR_001]] Repetida.
            [[OCR_002]] Tercera.
        """.trimIndent()
        assertTrue(MarkedBatchParser.parse(output, expected).isEmpty())
    }

    @Test
    fun rejectsOutputWithInventedMarker() {
        val output = """
            [[OCR_000]] Primera.
            [[OCR_007]] Inventada.
            [[OCR_001]] Segunda.
            [[OCR_002]] Tercera.
        """.trimIndent()
        assertTrue(MarkedBatchParser.parse(output, expected).isEmpty())
    }

    @Test
    fun rejectsOutputWithoutAnyMarker() {
        val output = "Solo una traducción plana sin etiquetas."
        assertTrue(MarkedBatchParser.parse(output, expected).isEmpty())
    }

    @Test
    fun rejectsBlankSegmentForAnExpectedIndex() {
        val output = """
            [[OCR_000]]
            [[OCR_001]] Segunda.
        """.trimIndent()
        assertTrue(MarkedBatchParser.parse(output, expected.take(2)).isEmpty())
    }

    @Test
    fun emptyExpectedIndicesYieldEmptyMap() {
        assertTrue(MarkedBatchParser.parse("[[OCR_000]] algo", emptyList()).isEmpty())
    }
}
