package dev.chaldea.ocr.fusion

import android.os.CancellationSignal
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrErrorCode
import dev.chaldea.ocr.OcrException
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
    fun explicitEnglishHintSelectsThePaddleRoute() {
        assertEquals(true, isEnglishLanguage("en"))
        assertEquals(true, isEnglishLanguage("en-US"))
        assertEquals(false, isEnglishLanguage("ja"))
        assertEquals(false, isEnglishLanguage("es-419"))
    }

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
    fun latinOnlyPrimaryUsesTheSpaceAwareSecondary() {
        // Real output of both pinned models on ocr-tests/fgo_en/img_1.jpg.
        val chosen = selectFusedResult(
            Result.success(
                ocrResult("meiki", "SKIPY", "Jeanne", "Butwemightbeabletogetsomeinformationfomthe"),
            ),
        ) {
            Result.success(
                ocrResult("paddle", "SKIP", "Jeanne", "But we might be able to get some information from the"),
            )
        }

        assertEquals("paddle", chosen.engineId)
    }

    @Test
    fun chineseHanOnlyPrimaryIsReplacedByTheMultilingualSecondary() {
        // Real output of both pinned models on ocr-tests/fgo_story/ex_1.jpg (CN
        // client): MeikiOCR shreds the Chinese ideographs because it only knows
        // Japanese, while PaddleOCR reads them correctly. A Han-only read has no
        // kana, so the Japanese specialist must not win.
        val chosen = selectFusedResult(
            Result.success(ocrResult("meiki", "SKIPK", "Dr要曼", "理由我不清楚、不叫起来口。")),
        ) {
            Result.success(ocrResult("paddle", "SKIPH", "Dr.罗曼", "理由我不清楚，不过叫起来顺口，"))
        }

        assertEquals("paddle", chosen.engineId)
    }

    @Test
    fun chineseWithAHallucinatedKanaIsStillRoutedToTheSecondary() {
        // ocr-tests/fgo_story/ex_6.jpg: MeikiOCR misreads Chinese but hallucinates
        // one stray katakana (オ). A single kana among Han ideographs is not
        // natural Japanese, so the read must still go to PaddleOCR.
        val chosen = selectFusedResult(
            Result.success(ocrResult("meiki", "暑偶作業最後オ做的派……", "是肥,前輩??")),
        ) {
            Result.success(ocrResult("paddle", "暑假作業最後才做的派", "是吧，前輩？？"))
        }

        assertEquals("paddle", chosen.engineId)
    }

    @Test
    fun japaneseDialogueWithLatinUiStaysOnPrimary() {
        var consulted = false
        val chosen = selectFusedResult(
            Result.success(ocrResult("meiki", "SKIP", "LOG", "AUTO", "はい。")),
        ) {
            consulted = true
            Result.success(ocrResult("paddle", "SKIP", "LOG", "AUTO", "はい。"))
        }

        assertEquals("meiki", chosen.engineId)
        assertFalse("One Japanese line is enough to skip the second pass.", consulted)
    }

    @Test
    fun middleDotReadInsideEnglishDoesNotCountAsJapanese() {
        // MeikiOCR reads the hyphen of ocr-tests/rendered_en.png as a katakana middle dot.
        val chosen = selectFusedResult(
            Result.success(ocrResult("meiki", "Fate/GrandOrder・ChaldeaTranslator")),
        ) {
            Result.success(ocrResult("paddle", "Fate/Grand Order - Chaldea Translator"))
        }

        assertEquals("paddle", chosen.engineId)
    }

    @Test
    fun latinOnlyPrimaryRecoversJapaneseItMissed() {
        val chosen = selectFusedResult(Result.success(ocrResult("meiki", "SKIP", "LOG"))) {
            Result.success(ocrResult("paddle", "SKIP", "LOG", "『違う』"))
        }

        assertEquals("paddle", chosen.engineId)
    }

    @Test
    fun latinOnlyPrimaryIsKeptWhenSecondaryDoesNotImproveIt() {
        val primary = ocrResult("meiki", "Iaskyou!AreyoumyMaster?")

        assertSame(primary, selectFusedResult(Result.success(primary), null))
        assertSame(primary, selectFusedResult(Result.success(primary)) { Result.success(ocrResult("paddle", "£")) })
        assertSame(
            primary,
            selectFusedResult(Result.success(primary)) {
                Result.failure<OcrResult>(IllegalStateException("paddle failed"))
            },
        )
    }

    @Test
    fun cancelledSecondaryPassIsPropagated() {
        val cancelled = OcrException(OcrErrorCode.CANCELLED, "cancelled")

        val thrown = assertThrows(OcrException::class.java) {
            selectFusedResult(Result.success(ocrResult("meiki", "Jeanne"))) {
                Result.failure<OcrResult>(cancelled)
            }
        }

        assertSame(cancelled, thrown)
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
