package dev.chaldea.ocr.mlkit

import android.graphics.Rect
import android.os.CancellationSignal
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrErrorCode
import dev.chaldea.ocr.OcrException
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import dev.chaldea.ocr.throwIfOcrCancelled
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Google ML Kit Text Recognition v2 Latin adapter.
 *
 * Why it is the best on-device reader for English (and other Latin) UI text:
 * the bundled Latin recognizer is tuned for rendered interface text, ships
 * with the APK (no model download) and returns fast line-level boxes.
 *
 * Limits handled here instead of failing silently:
 * - Latin script only. An explicit Japanese/Chinese/Korean hint raises
 *   INVALID_INPUT rather than returning garbled text.
 * - Vertical Japanese is not reliably supported upstream; callers must route
 *   vertical content to the Paddle engine.
 * - ML Kit exposes no confidence values; TextRegion.confidence stays null.
 * - Recognition is asynchronous upstream; this adapter blocks the caller
 *   thread with a latch so the OcrEngine contract stays synchronous.
 */
class MlKitLatinOcrEngine : OcrEngine {

    override val engineId: String = "mlkit-text-recognition-v2-latin"

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private var closed = false

    @Synchronized
    override fun recognize(
        input: OcrInput,
        options: OcrOptions,
        cancellationSignal: CancellationSignal?,
    ): OcrResult {
        if (closed) throw OcrException(OcrErrorCode.ENGINE_CLOSED, "ML Kit engine is closed.")
        throwIfOcrCancelled(cancellationSignal)
        input.requireUsable()
        val hint = options.languageTags.firstOrNull()?.let { Locale.forLanguageTag(it).language }
        if (hint != null && hint in NON_LATIN_LANGUAGES) {
            throw OcrException(
                OcrErrorCode.INVALID_INPUT,
                "The Latin ML Kit recognizer cannot read '$hint'; route this block to the Paddle engine.",
            )
        }

        val started = System.nanoTime()
        val text = input.acquireCpuBitmap().use { lease ->
            throwIfOcrCancelled(cancellationSignal)
            awaitRecognition(InputImage.fromBitmap(lease.bitmap, 0))
        }
        throwIfOcrCancelled(cancellationSignal)

        val regions = text?.textBlocks.orEmpty().asSequence()
            .flatMap { it.lines.asSequence() }
            .take(options.maxRegions)
            .mapNotNull { line ->
                val bounds: Rect = line.boundingBox ?: return@mapNotNull null
                if (line.text.isBlank()) return@mapNotNull null
                if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return@mapNotNull null
                TextRegion(
                    text = line.text,
                    bounds = TextBounds(
                        left = bounds.left.coerceIn(0, input.width),
                        top = bounds.top.coerceIn(0, input.height),
                        right = bounds.right.coerceIn(1, input.width),
                        bottom = bounds.bottom.coerceIn(1, input.height),
                    ),
                    confidence = null,
                    languageTag = options.languageTags.firstOrNull(),
                )
            }
            .toList()

        return OcrResult(
            imageWidth = input.width,
            imageHeight = input.height,
            regions = regions,
            engineId = engineId,
            processingTimeMillis = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L),
        )
    }

    private fun awaitRecognition(image: InputImage): Text? {
        val latch = CountDownLatch(1)
        var outcome: Text? = null
        var failure: Exception? = null
        recognizer.process(image)
            .addOnSuccessListener { value ->
                outcome = value
                latch.countDown()
            }
            .addOnFailureListener { error ->
                failure = if (error is Exception) error else RuntimeException(error)
                latch.countDown()
            }
        if (!latch.await(MLKIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            throw OcrException(
                OcrErrorCode.RECOGNITION_FAILED,
                "ML Kit recognition timed out after $MLKIT_TIMEOUT_MS ms.",
            )
        }
        failure?.let { error ->
            throw OcrException(OcrErrorCode.RECOGNITION_FAILED, "ML Kit recognition failed.", error)
        }
        return outcome
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { recognizer.close() }
    }

    private companion object {
        val NON_LATIN_LANGUAGES = setOf("ja", "zh", "ko")
        const val MLKIT_TIMEOUT_MS = 10_000L
    }
}
