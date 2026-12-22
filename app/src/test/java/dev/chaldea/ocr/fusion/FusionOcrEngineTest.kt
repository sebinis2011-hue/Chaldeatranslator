package dev.chaldea.ocr.fusion

import android.os.CancellationSignal
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Behavioural contract of the Chaldea OCR fusion (MeikiOCR primary + PaddleOCR fallback).
 *
 * The selection policy is a pure function ([selectFusedResult]) so it is exercised here
 * without Android engine plumbing.
 */
class FusionOcrEngineTest {

    @Test
    fun engineIdComposesPrimaryAndFallback() {
        val engine = FusionOcrEngine(
            FakeEngine("meiki-ocr-onnx-android-v0") { ocrResult("meiki-ocr-onnx-android-v0") },
            FakeEngine("paddleocr-android-ppocrv6") { ocrResult("paddleocr-android-ppocrv6") },
        )
        assertEquals(
            "chaldea-fusion[meiki-ocr-onnx-android-v0+paddleocr-android-ppocrv6]",
            engine.engineId,
        )
    }

    @Test
    fun engineIdOmitsMissingFallback() {
        val engine = FusionOcrEngine(
            FakeEngine("meiki-ocr-onnx-android-v0") { ocrResult("meiki-ocr-onnx-android-v0") },
            fallback = null,
        )
        assertEquals("chaldea-fusion[meiki-ocr-onnx-android-v0]", engine.engineId)
    }

    @Test
    fun closeClosesBothWrappedEngines() {
        val primary = FakeEngine("primary") { ocrResult("primary") }
        val fallback = FakeEngine("fallback") { ocrResult("fallback") }

        FusionOcrEngine(primary, fallback).close()

        assertEquals(1, primary.closeCount)
        assertEquals(1, fallback.closeCount)
    }

    @Test
    fun primaryTextWinsAndSecondaryIsNotConsulted() {
        var consulted = false
        val chosen = selectFusedResult(Result.success(ocrResult("primary", "オルガマリー"))) {
            consulted = true
            Result.success(ocrResult("secondary", "才儿力了少一"))
        }

        assertEquals("primary", chosen.engineId)
        assertFalse("Secondary engine must not run when the primary found text.", consulted)
    }

    @Test
    fun blankPrimaryFallsBackToSecondary() {
        val chosen = selectFusedResult(Result.success(ocrResult("primary", "   "))) {
            Result.success(ocrResult("secondary", "オルガマリー"))
        }

        assertEquals("secondary", chosen.engineId)
    }

    @Test
    fun nonBlankPrimaryLatinTextIsKeptWithoutFallback() {
        // MeikiOCR reads Latin letters but drops spaces; the fusion keeps that result
        // instead of silently swapping in the space-aware secondary engine. This test
        // pins the current, known limitation so any future "route Latin to Paddle"
        // change is an explicit decision.
        var consulted = false
        val chosen = selectFusedResult(Result.success(ocrResult("meiki", "Iaskyou!AreyoumyMaster?"))) {
            consulted = true
            Result.success(ocrResult("paddle", "I ask you! Are you my Master?"))
        }

        assertEquals("meiki", chosen.engineId)
        assertFalse(consulted)
    }

    @Test
    fun bothBlankKeepsPrimaryResult() {
        val primary = ocrResult("primary", "")
        val chosen = selectFusedResult(Result.success(primary)) {
            Result.success(ocrResult("secondary", ""))
        }

        assertSame(primary, chosen)
    }

    @Test
    fun primaryFailureWithoutFallbackPropagates() {
        val error = IllegalStateException("meiki failed")

        val thrown = assertThrows(IllegalStateException::class.java) {
            selectFusedResult(Result.failure<OcrResult>(error), null)
        }

        assertSame(error, thrown)
    }

    @Test
    fun primaryFailureUsesSecondaryText() {
        val chosen = selectFusedResult(Result.failure<OcrResult>(IllegalStateException("meiki failed"))) {
            Result.success(ocrResult("secondary", "text"))
        }

        assertEquals("secondary", chosen.engineId)
    }

    @Test
    fun bothFailuresPropagateSecondaryFailure() {
        val secondaryError = IllegalStateException("paddle failed")

        val thrown = assertThrows(IllegalStateException::class.java) {
            selectFusedResult(Result.failure<OcrResult>(IllegalStateException("meiki failed"))) {
                Result.failure<OcrResult>(secondaryError)
            }
        }

        assertSame(secondaryError, thrown)
    }

    private class FakeEngine(
        override val engineId: String,
        private val produce: () -> OcrResult,
    ) : OcrEngine {
        var closeCount = 0

        override fun recognize(
            input: OcrInput,
            options: OcrOptions,
            cancellationSignal: CancellationSignal?,
        ): OcrResult = produce()

        override fun close() {
            closeCount++
        }
    }

    private fun region(text: String): TextRegion =
        TextRegion(text = text, bounds = TextBounds(0, 0, 10, 10), confidence = 0.9f)

    private fun ocrResult(engineId: String, vararg texts: String): OcrResult =
        OcrResult(100, 100, texts.map(::region), engineId)
}
