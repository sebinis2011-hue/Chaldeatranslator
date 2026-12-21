package com.sebinis2011.chaldeatranslator.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePayloadCodecTest {

    @Test
    fun roundTripsCompletePayload() {
        val encoded = NativePayloadCodec.encode("Hola mundo.", NativePayloadCodec.GenerationStatus.COMPLETE, 7)
        val result = NativePayloadCodec.decode(encoded)
        assertEquals("Hola mundo.", result.text)
        assertEquals(NativePayloadCodec.GenerationStatus.COMPLETE, result.status)
        assertEquals(7, result.tokensGenerated)
        assertTrue(result.isComplete)
    }

    @Test
    fun preservesMultilineJapaneseText() {
        val text = "一文目。\n二文目。 — “引用”"
        val result = NativePayloadCodec.decode(NativePayloadCodec.encode(text, NativePayloadCodec.GenerationStatus.TRUNCATED, 512))
        assertEquals(text, result.text)
        assertEquals(NativePayloadCodec.GenerationStatus.TRUNCATED, result.status)
        assertFalse(result.isComplete)
    }

    @Test
    fun decodesCanceledPayload() {
        val result = NativePayloadCodec.decode(
            NativePayloadCodec.encode("Parcial", NativePayloadCodec.GenerationStatus.CANCELED, 12)
        )
        assertEquals(NativePayloadCodec.GenerationStatus.CANCELED, result.status)
        assertEquals("Parcial", result.text)
    }

    @Test
    fun plainTextWithoutMetadataIsLegacy() {
        val result = NativePayloadCodec.decode("Salida antigua sin metadatos.")
        assertEquals("Salida antigua sin metadatos.", result.text)
        assertEquals(NativePayloadCodec.GenerationStatus.LEGACY, result.status)
        assertNull(result.tokensGenerated)
    }

    @Test
    fun unknownStatusFallsBackToError() {
        val result = NativePayloadCodec.decode("x\u0000${NativePayloadCodec.META_PREFIX}DESCONOCIDO|3")
        assertEquals(NativePayloadCodec.GenerationStatus.ERROR, result.status)
        assertEquals("x", result.text)
    }

    @Test
    fun nonNumericTokenCountDoesNotCrash() {
        val result = NativePayloadCodec.decode("x\u0000${NativePayloadCodec.META_PREFIX}COMPLETE|abc")
        assertEquals(NativePayloadCodec.GenerationStatus.COMPLETE, result.status)
        assertNull(result.tokensGenerated)
    }
}
