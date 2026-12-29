package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MarkedBatchParserTest {
    @Test fun parsesThreeDigitMarkers() {
        val parsed = MarkedBatchParser.parse(
            "[[OCR_000]] Hola, Master.\n[[OCR_001]] Usa tu Command Spell."
        )
        assertEquals("Hola, Master.", parsed[0])
        assertEquals("Usa tu Command Spell.", parsed[1])
    }

    @Test fun acceptsUnpaddedMarkers() {
        val parsed = MarkedBatchParser.parse("[[OCR_0]] Uno\n[[OCR_12]] Doce")
        assertEquals("Uno", parsed[0])
        assertEquals("Doce", parsed[12])
    }

    @Test fun keepsFirstOccurrenceOfDuplicatedId() {
        val parsed = MarkedBatchParser.parse(
            "[[OCR_000]] Primera\n[[OCR_000]] Segunda"
        )
        assertEquals("Primera", parsed[0])
    }

    @Test fun joinsContinuationLinesWithSpace() {
        val parsed = MarkedBatchParser.parse("[[OCR_000]] Hola,\nMaster.")
        assertEquals("Hola, Master.", parsed[0])
    }

    @Test fun stripsMarkdownFences() {
        val parsed = MarkedBatchParser.parse("```\n[[OCR_000]] Texto\n```")
        assertEquals("Texto", parsed[0])
    }

    @Test fun ignoresBlankValues() {
        val parsed = MarkedBatchParser.parse("[[OCR_000]]   \n[[OCR_001]] Valido")
        assertFalse(parsed.containsKey(0))
        assertEquals("Valido", parsed[1])
    }
}
