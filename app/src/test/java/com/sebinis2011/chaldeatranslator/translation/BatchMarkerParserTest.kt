package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchMarkerParserTest {

    private fun parse(output: String, ids: Set<Int>) = BatchMarkerParser.parse(output, ids)

    @Test
    fun parsesWellFormedBatch() {
        val result = parse(
            """
            [[OCR_000]] El destino es cruel.
            [[OCR_002]] Que la luna nos guarde.
            """.trimIndent(),
            setOf(0, 2)
        )
        assertEquals(mapOf(0 to "El destino es cruel.", 2 to "Que la luna nos guarde."), result.translations)
        assertTrue(result.isTrustworthy)
    }

    @Test
    fun joinsContinuationLinesIntoSameSegment() {
        val result = parse(
            """
            [[OCR_001]] Primera línea
            que continúa aquí.
            [[OCR_003]] Otra.
            """.trimIndent(),
            setOf(1, 3)
        )
        assertEquals("Primera línea que continúa aquí.", result.translations[1])
        assertEquals("Otra.", result.translations[3])
        assertTrue(result.isTrustworthy)
    }

    @Test
    fun stripsCodeFences() {
        val result = parse(
            """
            ```[[OCR_000]] Traducción```
            """.trimIndent(),
            setOf(0)
        )
        assertEquals("Traducción", result.translations[0])
        assertTrue(result.isTrustworthy)
    }

    @Test
    fun dropsIdsOutsideRequestedBatch() {
        val result = parse(
            """
            [[OCR_000]] Pedida.
            [[OCR_007]] No pedida.
            """.trimIndent(),
            setOf(0)
        )
        assertEquals(mapOf(0 to "Pedida."), result.translations)
        assertEquals(setOf(7), result.outOfBatchIds)
        assertTrue(result.isTrustworthy)
    }

    @Test
    fun duplicateIdIsDroppedSoCallerFallsBackPerBlock() {
        val result = parse(
            """
            [[OCR_000]] Primera versión.
            [[OCR_001]] Suyo.
            [[OCR_000]] Segunda versión.
            """.trimIndent(),
            setOf(0, 1)
        )
        assertFalse(result.translations.containsKey(0))
        assertEquals(mapOf(1 to "Suyo."), result.translations)
        assertEquals(setOf(0), result.duplicateIds)
        assertFalse(result.isTrustworthy)
    }

    @Test
    fun malformedMarkerInvalidatesWholeBatch() {
        val result = parse(
            """
            [[OCR_000]] Correcta.
            [[OCR_12]] Malformada.
            """.trimIndent(),
            setOf(0)
        )
        assertTrue(result.malformedMarkerFound)
        assertTrue(result.translations.isEmpty())
        assertFalse(result.isTrustworthy)
    }

    @Test
    fun malformedVariantWithoutUnderscoreInvalidatesBatch() {
        val result = parse("[[OCR013]] Malformada.", setOf(13))
        assertTrue(result.malformedMarkerFound)
        assertTrue(result.translations.isEmpty())
    }

    @Test
    fun missingIdsAreSimplyAbsent() {
        val result = parse("[[OCR_000]] Única.", setOf(0, 1, 5))
        assertEquals(mapOf(0 to "Única."), result.translations)
        assertTrue(result.isTrustworthy)
    }

    @Test
    fun blankSegmentValuesAreOmitted() {
        val result = parse("[[OCR_000]]\n[[OCR_001]]   \n", setOf(0, 1))
        assertTrue(result.translations.isEmpty())
        assertTrue(result.isTrustworthy)
    }

    @Test
    fun truncatedOutputKeepsParsedPrefixWithoutInventingBlocks() {
        // Model output cut mid-segment: earlier complete segments survive,
        // the truncated tail must not map to another block.
        val result = parse(
            """
            [[OCR_000]] Completa.
            [[OCR_001]] Corte a medi
            """.trimIndent(),
            setOf(0, 1, 2)
        )
        assertEquals(mapOf(0 to "Completa.", 1 to "Corte a medi"), result.translations)
        assertFalse(result.translations.containsKey(2))
        assertTrue(result.isTrustworthy)
    }
}
