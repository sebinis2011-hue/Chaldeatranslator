package dev.chaldea.ocr.fusion

import android.os.CancellationSignal
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Behavioural contract of the Chaldea OCR fusion (single engine merging MeikiOCR
 * and PaddleOCR). The merge policy is a pure function ([fuseRegions]) so it is
 * exercised here without Android engine plumbing.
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
    fun nonOverlappingRegionsFromBothEnginesAreMerged() {
        val primary = ocrResult("meiki", region("オルガマリー", 0, 0, 40, 10))
        val secondary = ocrResult("paddle", region("BONUS", 50, 60, 90, 70))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(2, fused.regions.size)
        assertEquals("オルガマリー", fused.regions[0].text)
        assertEquals("BONUS", fused.regions[1].text)
    }

    @Test
    fun overlappingDuplicateIsKeptOnceAndHigherConfidenceWins() {
        val primary = ocrResult("meiki", region("オルガ", 0, 0, 40, 10, confidence = 0.40f))
        val secondary = ocrResult("paddle", region("オルガマリー", 1, 1, 41, 11, confidence = 0.95f))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(1, fused.regions.size)
        assertEquals("オルガマリー", fused.regions[0].text)
    }

    @Test
    fun overlappingDuplicatePrefersPrimaryOnEqualConfidence() {
        val primary = ocrResult("meiki", region("primary", 0, 0, 40, 10, confidence = 0.80f))
        val secondary = ocrResult("paddle", region("secondary", 1, 1, 41, 11, confidence = 0.80f))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(1, fused.regions.size)
        assertEquals("primary", fused.regions[0].text)
    }

    @Test
    fun spaceAwareSecondaryWinsOverUnspacedPrimaryEvenAtLowerConfidence() {
        // MeikiOCR (primary) glues English words together; PaddleOCR (secondary)
        // keeps the spaces. The spaced reading must win on an overlapping box even
        // though the primary scored higher, otherwise English dialogue reaches the
        // translator as one unreadable token.
        val primary = ocrResult("meiki", region("Iaskyou!AreyoumyMaster?", 0, 0, 95, 20, confidence = 0.90f))
        val secondary = ocrResult("paddle", region("I ask you! Are you my Master?", 1, 1, 96, 21, confidence = 0.30f))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(1, fused.regions.size)
        assertEquals("I ask you! Are you my Master?", fused.regions[0].text)
    }

    @Test
    fun unspacedPrimaryIsKeptWhenSecondaryIsAlsoUnspaced() {
        // The space-aware rule only fires when the secondary actually carries word
        // boundaries; otherwise confidence still decides, keeping the primary.
        val primary = ocrResult("meiki", region("MENU", 0, 0, 40, 10, confidence = 0.90f))
        val secondary = ocrResult("paddle", region("MENU", 1, 1, 41, 11, confidence = 0.40f))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(1, fused.regions.size)
        assertEquals("MENU", fused.regions[0].text)
    }

    @Test
    fun japanesePrimaryIsNeverReplacedByALatinSpacedSecondary() {
        // A CJK reading is MeikiOCR's home turf: it must not be swapped for a
        // spaced Latin reading the secondary produced from the same box.
        val primary = ocrResult("meiki", region("マスター、行きましょう", 0, 0, 95, 20, confidence = 0.40f))
        val secondary = ocrResult("paddle", region("masuta, ikimashou desu", 1, 1, 96, 21, confidence = 0.95f))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(1, fused.regions.size)
        assertEquals("マスター、行きましょう", fused.regions[0].text)
    }

    @Test
    fun spacedJapaneseSecondaryDoesNotOverrideThePrimary() {
        // PaddleOCR sometimes injects spaces between kana. Japanese never uses
        // inter-word spaces, so a spaced Japanese reading is a defect and must not
        // beat the primary even when the space rule would otherwise apply.
        val primary = ocrResult("meiki", region("マスター、行きましょう", 0, 0, 95, 20, confidence = 0.90f))
        val secondary = ocrResult("paddle", region("マスター、 行きましょう", 1, 1, 96, 21, confidence = 0.40f))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(1, fused.regions.size)
        assertEquals("マスター、行きましょう", fused.regions[0].text)
    }

    @Test
    fun emptyPrimaryStillMergesSecondaryText() {
        val primary = ocrResult("meiki")
        val secondary = ocrResult("paddle", region("I ask you!", 5, 5, 60, 15))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(1, fused.regions.size)
        assertEquals("I ask you!", fused.regions[0].text)
    }

    @Test
    fun blankSecondaryRegionsAreIgnored() {
        val primary = ocrResult("meiki", region("text", 0, 0, 10, 10))
        val secondary = ocrResult("paddle", region("   ", 0, 0, 10, 10))

        val fused = fuseRegions(Result.success(primary), Result.success(secondary))

        assertEquals(1, fused.regions.size)
        assertEquals("text", fused.regions[0].text)
    }

    @Test
    fun primaryFailureUsesSecondaryText() {
        val chosen = fuseRegions(
            Result.failure(IllegalStateException("meiki failed")),
            Result.success(ocrResult("secondary", region("text", 0, 0, 10, 10))),
        )

        assertEquals("secondary", chosen.engineId)
        assertEquals(1, chosen.regions.size)
    }

    @Test
    fun successWithoutFallbackKeepsPrimary() {
        val primary = ocrResult("primary", region("text", 0, 0, 10, 10))

        val chosen = fuseRegions(Result.success(primary), null)

        assertSame(primary, chosen)
    }

    @Test
    fun primaryFailureWithoutFallbackPropagates() {
        val error = IllegalStateException("meiki failed")

        val thrown = assertThrows(IllegalStateException::class.java) {
            fuseRegions(Result.failure<OcrResult>(error), null)
        }

        assertSame(error, thrown)
    }

    @Test
    fun bothFailuresPropagateSecondaryFailure() {
        val secondaryError = IllegalStateException("paddle failed")

        val thrown = assertThrows(IllegalStateException::class.java) {
            fuseRegions(
                Result.failure(IllegalStateException("meiki failed")),
                Result.failure(secondaryError),
            )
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

    private fun region(
        text: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        confidence: Float? = 0.9f,
    ): TextRegion = TextRegion(text = text, bounds = TextBounds(left, top, right, bottom), confidence = confidence)

    private fun ocrResult(engineId: String, vararg regions: TextRegion): OcrResult =
        OcrResult(100, 100, regions.toList(), engineId)
}
