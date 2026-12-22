package dev.chaldea.ocr.fusion

import android.os.CancellationSignal
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrErrorCode
import dev.chaldea.ocr.OcrException
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult

/**
 * Fused Chaldea OCR engine: MeikiOCR first, PaddleOCR as a secondary opinion.
 *
 * The MeikiOCR models are purpose-built for rendered Japanese video-game text, so the
 * primary engine handles the common case. When the primary returns no recognizable
 * text (or fails outright), the secondary engine is consulted before giving up, which
 * keeps Latin UI strings and unusual layouts covered.
 *
 * Both engines receive the same input; the fused result reports this engine's
 * [engineId] so callers can attribute output to the fusion. Threaded exactly like the
 * wrapped engines: run [recognize] off the main thread.
 */
class FusionOcrEngine(
    private val primary: OcrEngine,
    private val fallback: OcrEngine?,
) : OcrEngine {

    override val engineId: String = buildString {
        append("chaldea-fusion[")
        append(primary.engineId)
        if (fallback != null) {
            append('+')
            append(fallback.engineId)
        }
        append(']')
    }

    private var closed = false

    @Synchronized
    override fun recognize(
        input: OcrInput,
        options: OcrOptions,
        cancellationSignal: CancellationSignal?,
    ): OcrResult {
        if (closed) throw OcrException(OcrErrorCode.ENGINE_CLOSED, "OCR engine is closed.")

        val primaryResult = runCatching { primary.recognize(input, options, cancellationSignal) }
        val secondaryProvider: (() -> Result<OcrResult>)? = fallback?.let { engine ->
            { runCatching { engine.recognize(input, options, cancellationSignal) } }
        }
        return selectFusedResult(primaryResult, secondaryProvider).fused()
    }

    private fun OcrResult.fused(): OcrResult =
        OcrResult(imageWidth, imageHeight, regions, engineId, processingTimeMillis)

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { primary.close() }
        runCatching { fallback?.close() }
    }
}

/**
 * Fusion policy, extracted so it can be unit-tested without Android plumbing.
 *
 * The primary engine wins whenever it produced any non-blank text. Otherwise the
 * secondary engine is consulted lazily (via [recognizeSecondary], only when needed)
 * and used when it found text. If neither found text, whatever succeeded is kept; if
 * both failed, the secondary failure is propagated.
 */
internal fun selectFusedResult(
    primary: Result<OcrResult>,
    recognizeSecondary: (() -> Result<OcrResult>)?,
): OcrResult {
    val primaryValue = primary.getOrNull()
    if (primaryValue != null && primaryValue.hasRecognizedText()) return primaryValue
    if (recognizeSecondary == null) return primary.getOrThrow()

    val secondary = recognizeSecondary()
    val secondaryValue = secondary.getOrNull()
    if (secondaryValue != null && secondaryValue.hasRecognizedText()) return secondaryValue

    primaryValue?.let { return it }
    secondaryValue?.let { return it }
    return primary.getOrElse { secondary.getOrThrow() }
}

private fun OcrResult.hasRecognizedText(): Boolean = regions.any { it.text.isNotBlank() }
