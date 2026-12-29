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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioural contract of the Chaldea OCR fusion (MeikiOCR + PaddleOCR merged
 * region by region). The policy is a set of pure functions ([resolveFusion],
 * [needsSecondaryOpinion], [fuseRegions]) exercised here without Android engine
 * plumbing.
 */
class FusionOcrEngineTest {

    private val fusionId = "chaldea-fusion[primary+secondary]"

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

    // --- When a second pass is worth paying for -----------------------------

    @Test
    fun cleanJapaneseDoesNotNeedASecondPass() {
        assertFalse(needsSecondaryOpinion(ocrResult("meiki", region("SKIP"), region("LOG"), region("はい。"))))
    }

    @Test
    fun blankResultNeedsASecondPass() {
        assertTrue(needsSecondaryOpinion(ocrResult("meiki", region("   "))))
        assertTrue(needsSecondaryOpinion(ocrResult("meiki")))
    }

    @Test
    fun latinOnlyResultNeedsASecondPass() {
        // MeikiOCR drops the spaces and misreads English letters.
        assertTrue(needsSecondaryOpinion(ocrResult("meiki", region("Jeanne"), region("Butwemightbeable"))))
    }

    @Test
    fun reachingTheDetectionCapNeedsASecondPass() {
        val regions = (0 until MEIKI_BOX_CAP).map { i -> region("あ", top = i * 10, bottom = i * 10 + 8) }
        assertTrue(needsSecondaryOpinion(ocrResult("meiki", *regions.toTypedArray())))
    }

    @Test
    fun aNearLimitLineNeedsASecondPass() {
        // MeikiOCR wraps a line at ~48 characters, so a near-limit line may be cut.
        assertTrue(needsSecondaryOpinion(ocrResult("meiki", region("あ".repeat(MEIKI_LINE_SOFT_LIMIT)))))
    }

    // --- Whole-result selection --------------------------------------------

    @Test
    fun trustworthyJapaneseSkipsTheSecondPass() {
        var consulted = false
        val chosen = resolveFusion(Result.success(ocrResult("meiki", region("SKIP"), region("はい。"))), {
            consulted = true
            Result.success(ocrResult("paddle", region("SKIP"), region("はい。")))
        }, fusionId)

        assertFalse("Secondary engine must not run for clean Japanese.", consulted)
        assertEquals(fusionId, chosen.engineId)
        assertEquals(listOf("SKIP", "はい。"), chosen.regions.map { it.text })
    }

    @Test
    fun forceSecondaryConsultsTheSecondaryEvenForCleanJapanese() {
        var consulted = false
        val chosen = resolveFusion(
            Result.success(
                ocrResult("meiki", region("SKIP", 0, 0, 100, 20), region("はい。", 0, 40, 100, 60)),
            ),
            {
                consulted = true
                Result.success(
                    ocrResult("paddle", region("SKIP", 0, 0, 100, 20), region("はい。", 0, 40, 100, 60)),
                )
            },
            fusionId,
            forceSecondary = true,
        )

        assertTrue("Accuracy-first mode must always run the secondary.", consulted)
        assertEquals(fusionId, chosen.engineId)
        assertEquals(listOf("SKIP", "はい。"), chosen.regions.map { it.text })
    }

    @Test
    fun forceSecondaryRecoversALineThePrimaryDropped() {
        // war101_header: the primary read one line and missed '第一特異点 A.D.1431'.
        val primary = ocrResult("meiki", region("邪竜有年戦争オルレアン", 0, 0, 400, 40))
        val secondary = ocrResult(
            "paddle",
            region("邪竜百年戦争オルレアン", 0, 0, 400, 40),
            region("第一特異点 A.D.1431", 0, 40, 400, 80),
        )

        val lazy = resolveFusion(Result.success(primary), { Result.success(secondary) }, fusionId)
        val thorough = resolveFusion(
            Result.success(primary),
            { Result.success(secondary) },
            fusionId,
            forceSecondary = true,
        )

        assertFalse("Clean Japanese must not trigger a lazy second pass.", "第一特異点 A.D.1431" in lazy.regions.map { it.text })
        assertTrue(
            "Accuracy-first mode must recover the missed line.",
            "第一特異点 A.D.1431" in thorough.regions.map { it.text },
        )
    }

    @Test
    fun accuracyFirstModeDoesNotChangeDialogueOutput() {
        // FGO dialogue has no ground truth in unit tests, but the harness showed
        // that fusing clean Japanese yields the same lines as the lazy policy.
        val primary = ocrResult("meiki", region("はい。", 0, 0, 100, 20))
        val secondary = ocrResult("paddle", region("はい。", 0, 0, 100, 20))

        val lazy = resolveFusion(Result.success(primary), { Result.success(secondary) }, fusionId)
        val thorough = resolveFusion(
            Result.success(primary),
            { Result.success(secondary) },
            fusionId,
            forceSecondary = true,
        )

        assertEquals(lazy.regions.map { it.text }, thorough.regions.map { it.text })
    }

    @Test
    fun blankPrimaryFallsBackToSecondary() {
        val chosen = resolveFusion(
            Result.success(ocrResult("meiki", region("   "))),
            { Result.success(ocrResult("paddle", region("オルガマリー"))) },
            fusionId,
        )

        assertEquals(fusionId, chosen.engineId)
        assertEquals(listOf("オルガマリー"), chosen.regions.map { it.text })
    }

    @Test
    fun latinOnlyPrimaryIsRepairedByTheSpaceAwareSecondary() {
        // Real output of both pinned models on ocr-tests/fgo_en/img_1.jpg.
        val primary = ocrResult(
            "meiki",
            region("SKIPY", 0, 0, 80, 20),
            region("Jeanne", 0, 20, 80, 40),
            region("Butwemightbeabletogetsomeinformationfomthe", 0, 40, 900, 60),
        )
        val secondary = ocrResult(
            "paddle",
            region("SKIP", 0, 0, 80, 20),
            region("Jeanne", 0, 20, 80, 40),
            region("But we might be able to get some information from the", 0, 40, 900, 60),
        )

        val chosen = resolveFusion(Result.success(primary), { Result.success(secondary) }, fusionId)

        assertEquals(fusionId, chosen.engineId)
        assertEquals(
            listOf("SKIP", "Jeanne", "But we might be able to get some information from the"),
            chosen.regions.map { it.text },
        )
    }

    @Test
    fun middleDotReadInsideEnglishDoesNotCountAsJapanese() {
        // MeikiOCR reads the hyphen of ocr-tests/rendered_en.png as a katakana middle dot.
        val chosen = resolveFusion(
            Result.success(ocrResult("meiki", region("Fate/GrandOrder・ChaldeaTranslator"))),
            { Result.success(ocrResult("paddle", region("Fate/Grand Order - Chaldea Translator"))) },
            fusionId,
        )

        assertEquals(listOf("Fate/Grand Order - Chaldea Translator"), chosen.regions.map { it.text })
    }

    @Test
    fun latinOnlyPrimaryRecoversJapaneseItMissed() {
        val primary = ocrResult("meiki", region("SKIP", 0, 0, 40, 20), region("LOG", 60, 0, 100, 20))
        val secondary = ocrResult(
            "paddle",
            region("SKIP", 0, 0, 40, 20),
            region("LOG", 60, 0, 100, 20),
            region("『違う』", 0, 40, 100, 60),
        )

        val chosen = resolveFusion(Result.success(primary), { Result.success(secondary) }, fusionId)

        val texts = chosen.regions.map { it.text }
        assertTrue("Japanese missed by the primary must be recovered.", "『違う』" in texts)
    }

    @Test
    fun latinOnlyPrimaryIsKeptWhenSecondaryDoesNotImproveIt() {
        val primary = ocrResult("meiki", region("Iaskyou!AreyoumyMaster?"))
        val weakSecondary = ocrResult("paddle", region("£"))

        val chosen = resolveFusion(Result.success(primary), { Result.success(weakSecondary) }, fusionId)

        assertEquals(listOf("Iaskyou!AreyoumyMaster?"), chosen.regions.map { it.text })
    }

    @Test
    fun cancelledSecondaryPassIsPropagated() {
        val cancelled = OcrException(OcrErrorCode.CANCELLED, "cancelled")

        val thrown = assertThrows(OcrException::class.java) {
            resolveFusion(Result.success(ocrResult("meiki", region("   "))), {
                Result.failure<OcrResult>(cancelled)
            }, fusionId)
        }

        assertSame(cancelled, thrown)
    }

    @Test
    fun bothBlankProducesNoRegions() {
        // Both engines read nothing usable: the fused result is empty, still
        // attributed to the fusion engine.
        val chosen = resolveFusion(
            Result.success(ocrResult("meiki", region("   "))),
            { Result.success(ocrResult("paddle", region("   "))) },
            fusionId,
        )

        assertEquals(fusionId, chosen.engineId)
        assertTrue(chosen.regions.isEmpty())
    }

    @Test
    fun primaryFailureWithoutFallbackPropagates() {
        val error = IllegalStateException("meiki failed")

        val thrown = assertThrows(IllegalStateException::class.java) {
            resolveFusion(Result.failure<OcrResult>(error), null, fusionId)
        }

        assertSame(error, thrown)
    }

    @Test
    fun primaryFailureUsesSecondaryText() {
        val chosen = resolveFusion(Result.failure<OcrResult>(IllegalStateException("meiki failed")), {
            Result.success(ocrResult("paddle", region("text")))
        }, fusionId)

        assertEquals(listOf("text"), chosen.regions.map { it.text })
    }

    @Test
    fun bothFailuresPropagateSecondaryFailure() {
        val secondaryError = IllegalStateException("paddle failed")

        val thrown = assertThrows(IllegalStateException::class.java) {
            resolveFusion(Result.failure<OcrResult>(IllegalStateException("meiki failed")), {
                Result.failure<OcrResult>(secondaryError)
            }, fusionId)
        }

        assertSame(secondaryError, thrown)
    }

    // --- Region-level merge -------------------------------------------------

    @Test
    fun bothJapaneseKeepsThePrimaryUnlessItTruncated() {
        val primary = ocrResult("meiki", region("こんにちは"))
        val secondary = ocrResult("paddle", region("こんにちは、"))
        assertEquals(listOf("こんにちは"), fuseRegions(primary.regions, secondary.regions).map { it.text })

        val cutPrimary = ocrResult("meiki", region("あ".repeat(MEIKI_LINE_SOFT_LIMIT)))
        val longerSecondary = ocrResult("paddle", region("あ".repeat(MEIKI_LINE_SOFT_LIMIT + 1)))
        assertEquals(MEIKI_LINE_SOFT_LIMIT + 1, fuseRegions(cutPrimary.regions, longerSecondary.regions).single().text.length)
    }

    @Test
    fun mergeKeepsReadingOrder() {
        val primary = ocrResult("meiki", region("い", 10, 60, 50, 80), region("あ", 10, 10, 50, 30))
        val secondary = ocrResult(
            "paddle",
            region("いい", 10, 60, 50, 80),
            region("ああ", 10, 10, 50, 30),
        )

        assertEquals(listOf("あ", "い"), fuseRegions(primary.regions, secondary.regions).map { it.text })
    }

    @Test
    fun singleCharacterSecondaryNoiseIsDropped() {
        val primary = ocrResult("meiki", region("はい。", 0, 0, 100, 20))
        val secondary = ocrResult(
            "paddle",
            region("はい。", 0, 0, 100, 20),
            region("・", 0, 40, 20, 60),
        )

        assertEquals(listOf("はい。"), fuseRegions(primary.regions, secondary.regions).map { it.text })
    }

    @Test
    fun emptySecondaryKeepsPrimaryRegionsUntouched() {
        val primary = ocrResult("meiki", region("はい。"))
        assertSame(primary.regions, fuseRegions(primary.regions, emptyList()))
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
        left: Int = 0,
        top: Int = 0,
        right: Int = 100,
        bottom: Int = 20,
    ): TextRegion = TextRegion(text = text, bounds = TextBounds(left, top, right, bottom), confidence = 0.9f)

    private fun ocrResult(engineId: String, vararg regions: TextRegion): OcrResult =
        OcrResult(2000, 2000, regions.toList(), engineId)
}
