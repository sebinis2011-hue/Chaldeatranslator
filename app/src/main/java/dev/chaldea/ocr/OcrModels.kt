package dev.chaldea.ocr

import java.util.ArrayList
import java.util.Collections
import java.util.Locale

/**
 * Stable BCP-47 language tags used by callers.
 *
 * Engine adapters map these language tags to engine-specific model identifiers
 * (for example, Tesseract uses "jpn" and "eng"). Do not expose engine model
 * filenames through the core API.
 */
object OcrLanguageTags {
    const val JAPANESE = "ja"
    const val ENGLISH = "en"
}

/**
 * Rectangle in pixels relative to the original input image.
 * Right and bottom are exclusive, matching Android's common rectangle convention.
 */
data class TextBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    init {
        require(left >= 0 && top >= 0) { "Bounds cannot start outside the image." }
        require(right > left && bottom > top) { "Bounds must have positive width and height." }
    }

    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** One recognized text region. Confidence is null when the engine does not provide it. */
data class TextRegion(
    val text: String,
    val bounds: TextBounds,
    val confidence: Float? = null,
    val languageTag: String? = null,
) {
    init {
        require(confidence == null || confidence.isFinite() && confidence in 0f..1f) {
            "Confidence must be a finite value between 0.0 and 1.0."
        }
        require(languageTag == null || languageTag.isNotBlank()) {
            "languageTag cannot be blank."
        }
    }
}

/** Preferred reading direction for text regions in a screenshot. */
enum class OcrWritingDirection {
    AUTO,
    HORIZONTAL,
    VERTICAL,
}

/**
 * Options shared by OCR engine adapters.
 *
 * Language hints use BCP-47 tags (for example, "ja" or "en-US"), not
 * engine-specific identifiers. An empty list lets the adapter choose its
 * documented default. The list is defensively copied and exposed as an
 * unmodifiable snapshot.
 */
class OcrOptions(
    languageTags: List<String> = emptyList(),
    val maxRegions: Int = 256,
    val preferAccurateRecognition: Boolean = false,
    val writingDirection: OcrWritingDirection = OcrWritingDirection.AUTO,
) {
    val languageTags: List<String> =
        Collections.unmodifiableList(ArrayList(languageTags))

    init {
        require(maxRegions > 0) { "maxRegions must be greater than zero." }
        require(this.languageTags.all(::isValidLanguageTag)) {
            "Language hints must be valid BCP-47 tags."
        }
    }
}

private fun isValidLanguageTag(tag: String): Boolean =
    tag.isNotBlank() && Locale.forLanguageTag(tag).language.isNotBlank()

/**
 * Structured OCR output. Every region uses the original input image coordinate space.
 * The region list is defensively copied and exposed as an unmodifiable snapshot.
 */
class OcrResult(
    val imageWidth: Int,
    val imageHeight: Int,
    regions: List<TextRegion>,
    val engineId: String,
    val processingTimeMillis: Long? = null,
    /** Optional per-stage timing from engines that expose profiling details. */
    val diagnostics: String? = null,
) {
    val regions: List<TextRegion> =
        Collections.unmodifiableList(ArrayList(regions))

    init {
        require(imageWidth > 0 && imageHeight > 0) { "Image dimensions must be positive." }
        require(engineId.isNotBlank()) { "engineId cannot be blank." }
        require(processingTimeMillis == null || processingTimeMillis >= 0) {
            "Processing time cannot be negative."
        }
        require(this.regions.all {
            it.bounds.right <= imageWidth && it.bounds.bottom <= imageHeight
        }) { "Every text region must fit inside the original image." }
    }
}

/** Stable, engine-independent failure categories for callers. */
enum class OcrErrorCode {
    INVALID_INPUT,
    UNSUPPORTED_IMAGE_FORMAT,
    MISSING_LANGUAGE_DATA,
    ENGINE_INITIALIZATION_FAILED,
    RECOGNITION_FAILED,
    ENGINE_CLOSED,
    CANCELLED,
}

/** Exception raised by an OCR adapter using a stable [OcrErrorCode]. */
class OcrException(
    val code: OcrErrorCode,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
