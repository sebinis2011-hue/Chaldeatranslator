package dev.chaldea.ocr

import android.os.CancellationSignal
import android.os.OperationCanceledException

/**
 * Adapter contract implemented by local OCR engines.
 *
 * Recognition is a blocking operation. Callers must execute it off the Android main
 * thread. Implementations must not upload the input image or recognized text.
 *
 * Implementations must:
 * - call [OcrInput.requireUsable] before reading bitmap pixels;
 * - check [cancellationSignal] before expensive work and between processing stages;
 * - throw [OcrException] with a stable [OcrErrorCode] for expected failures;
 * - return the original input dimensions in [OcrResult];
 * - map every detected box back to the original input-image coordinate space;
 * - return no more than [OcrOptions.maxRegions] regions;
 * - keep native resources owned by the adapter and release them in [close].
 *
 * Language hints in [OcrOptions] are BCP-47 tags (such as "ja" and "en").
 * Adapters map them to their own model identifiers and report the recognized
 * language on each [TextRegion] when the engine can determine it.
 *
 * Unless an implementation explicitly documents thread safety, callers must not invoke
 * [recognize] concurrently on the same engine instance or call [close] during recognition.
 */
interface OcrEngine : AutoCloseable {
    val engineId: String

    fun recognize(
        input: OcrInput,
        options: OcrOptions = OcrOptions(),
        cancellationSignal: CancellationSignal? = null,
    ): OcrResult

    override fun close() = Unit
}

/**
 * Converts Android cancellation into Chaldea OCR's stable typed failure.
 * Call this at safe checkpoints inside an engine adapter.
 */
fun throwIfOcrCancelled(cancellationSignal: CancellationSignal?) {
    try {
        cancellationSignal?.throwIfCanceled()
    } catch (cancelled: OperationCanceledException) {
        throw OcrException(
            code = OcrErrorCode.CANCELLED,
            message = "OCR recognition was cancelled.",
            cause = cancelled,
        )
    }
}
