package dev.chaldea.ocr.meiki

/**
 * Android-free port of the MeikiOCR post-processing pipeline.
 *
 * This mirrors `meikiocr/ocr.py` from https://github.com/rtr46/meikiocr (Apache-2.0)
 * so the on-device ONNX adapter selects the same characters, bounding boxes and
 * confidences as the reference Python implementation. The functions deliberately
 * avoid Android, Bitmap and ONNX types so they can be exercised by JVM unit tests.
 */
object MeikiOcrPostprocessing {

    // --- Model geometry (must match the pinned ONNX models) ---
    const val INPUT_DETECTION_WIDTH = 960
    const val INPUT_DETECTION_HEIGHT = 544
    const val INPUT_RECOGNITION_HEIGHT = 32
    const val INPUT_RECOGNITION_WIDTH = 960
    const val INPUT_VERTICAL_WIDTH = 32
    const val INPUT_VERTICAL_HEIGHT = 480
    const val VERTICAL_MAX_CONTENT_HEIGHT = 420
    const val VERTICAL_OVERLAP_PX = 64

    const val X_OVERLAP_THRESHOLD = 0.3f
    const val Y_OVERLAP_THRESHOLD = 0.3f

    private const val EPSILON = 1e-6

    /** Kanji pairs the recognizer occasionally emits reversed. */
    val SWAPPED_PAIRS: Map<String, String> = mapOf(
        "儡傀" to "傀儡",
        "談冗" to "冗談",
        "汰淘" to "淘汰",
        "沱滂" to "滂沱",
        "攣痙" to "痙攣",
        "酊酩" to "酩酊",
        "麭麺" to "麺麭",
        "哭慟" to "慟哭",
    )

    private val PUNCTUATION_TYPES = setOf(
        Character.CONNECTOR_PUNCTUATION.toInt(),
        Character.DASH_PUNCTUATION.toInt(),
        Character.START_PUNCTUATION.toInt(),
        Character.END_PUNCTUATION.toInt(),
        Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
        Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt(),
    )

    /** A text-line box in original image coordinates. */
    data class DetectedBox(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val isVertical: Boolean get() = height > width
    }

    /** Geometry of a single recognition crop, in original image coordinates. */
    data class CropMetadata(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val effectiveWidth: Int,
        val effectiveHeight: Int,
        val segmentIndex: Int = 0,
    ) {
        val cropWidth: Int get() = right - left
        val cropHeight: Int get() = bottom - top
    }

    /** One recognized character with an interval used for overlap suppression. */
    data class CharacterCandidate(
        val char: Char,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val confidence: Float,
        val intervalStart: Int,
        val intervalEnd: Int,
    )

    data class RecognizedLine(
        val text: String,
        val chars: List<CharacterCandidate>,
    )

    /** Vertical boxes taller than the model limit are split into overlapping segments. */
    data class VerticalSegment(
        val top: Int,
        val bottom: Int,
        val contentHeight: Int,
    )

    /**
     * Applies the detection head output: keep queries above [confidenceThreshold],
     * clamp to the image, and return boxes sorted top-to-bottom.
     *
     * @param boxes flat float array laid out as `[query, (x1, y1, x2, y2)]`.
     * @param scores per-query confidence scores.
     */
    fun postprocessDetection(
        boxes: FloatArray,
        scores: FloatArray,
        queryCount: Int,
        imageWidth: Int,
        imageHeight: Int,
        confidenceThreshold: Float,
    ): List<DetectedBox> {
        val detected = ArrayList<DetectedBox>()
        for (query in 0 until queryCount) {
            if (scores[query] <= confidenceThreshold) continue
            val base = query * 4
            detected.add(
                DetectedBox(
                    left = boxes[base].coerceIn(0f, imageWidth.toFloat()).toInt(),
                    top = boxes[base + 1].coerceIn(0f, imageHeight.toFloat()).toInt(),
                    right = boxes[base + 2].coerceIn(0f, imageWidth.toFloat()).toInt(),
                    bottom = boxes[base + 3].coerceIn(0f, imageHeight.toFloat()).toInt(),
                ),
            )
        }
        detected.sortBy { it.top }
        return detected
    }

    /**
     * Maps one horizontal recognition crop's raw characters back to original
     * coordinates. [boxes] is laid out as `[char, (x1, y1, x2, y2)]` in the model's
     * padded input space (960x32).
     */
    fun mapHorizontalCandidates(
        labels: IntArray,
        boxes: FloatArray,
        scores: FloatArray,
        count: Int,
        crop: CropMetadata,
        confidenceThreshold: Float,
    ): List<CharacterCandidate> {
        val candidates = ArrayList<CharacterCandidate>()
        val effectiveWidth = crop.effectiveWidth
        if (effectiveWidth <= 0 || crop.cropWidth <= 0 || crop.cropHeight <= 0) return candidates
        val effectiveWidthF = effectiveWidth.toFloat()
        for (index in 0 until count) {
            val score = scores[index]
            if (score < confidenceThreshold) continue
            val base = index * 4
            if (boxes[base] >= effectiveWidthF) continue
            val leftX = boxes[base].coerceAtMost(effectiveWidthF)
            val rightX = boxes[base + 2].coerceAtMost(effectiveWidthF)
            val mappedLeft = crop.left + ((leftX / effectiveWidthF) * crop.cropWidth).toInt()
            val mappedRight = crop.left + ((rightX / effectiveWidthF) * crop.cropWidth).toInt()
            val mappedTop = crop.top +
                ((boxes[base + 1] / INPUT_RECOGNITION_HEIGHT.toFloat()) * crop.cropHeight).toInt()
            val mappedBottom = crop.top +
                ((boxes[base + 3] / INPUT_RECOGNITION_HEIGHT.toFloat()) * crop.cropHeight).toInt()
            candidates.add(
                CharacterCandidate(
                    char = charOf(labels[index]),
                    left = mappedLeft,
                    top = mappedTop,
                    right = mappedRight,
                    bottom = mappedBottom,
                    confidence = score,
                    intervalStart = mappedLeft,
                    intervalEnd = mappedRight,
                ),
            )
        }
        return candidates
    }

    /**
     * Maps one vertical recognition crop's raw characters back to original
     * coordinates. [boxes] is in the model's padded input space (32x480).
     */
    fun mapVerticalCandidates(
        labels: IntArray,
        boxes: FloatArray,
        scores: FloatArray,
        count: Int,
        crop: CropMetadata,
        confidenceThreshold: Float,
    ): List<CharacterCandidate> {
        val candidates = ArrayList<CharacterCandidate>()
        val effectiveHeight = crop.effectiveHeight
        if (effectiveHeight <= 0 || crop.cropWidth <= 0 || crop.cropHeight <= 0) return candidates
        val effectiveHeightF = effectiveHeight.toFloat()
        val verticalWidthF = INPUT_VERTICAL_WIDTH.toFloat()
        for (index in 0 until count) {
            val score = scores[index]
            if (score < confidenceThreshold) continue
            val base = index * 4
            if (boxes[base + 1] >= effectiveHeightF) continue
            val topY = boxes[base + 1].coerceAtMost(effectiveHeightF)
            val bottomY = boxes[base + 3].coerceAtMost(effectiveHeightF)
            val mappedLeft = crop.left + ((boxes[base] / verticalWidthF) * crop.cropWidth).toInt()
            val mappedRight = crop.left + ((boxes[base + 2] / verticalWidthF) * crop.cropWidth).toInt()
            val mappedTop = crop.top + ((topY / effectiveHeightF) * crop.cropHeight).toInt()
            val mappedBottom = crop.top + ((bottomY / effectiveHeightF) * crop.cropHeight).toInt()
            if (mappedBottom <= mappedTop) continue
            candidates.add(
                CharacterCandidate(
                    char = charOf(labels[index]),
                    left = mappedLeft,
                    top = mappedTop,
                    right = mappedRight,
                    bottom = mappedBottom,
                    confidence = score,
                    intervalStart = mappedTop,
                    intervalEnd = mappedBottom,
                ),
            )
        }
        return candidates
    }

    /**
     * Selects one character per interval by descending confidence (NMS), fixes
     * reversed kanji pairs, and returns the assembled line ordered by position.
     *
     * @param overlapThreshold [X_OVERLAP_THRESHOLD] for horizontal or
     *   [Y_OVERLAP_THRESHOLD] for vertical text.
     */
    fun finalizeLine(
        candidates: List<CharacterCandidate>,
        overlapThreshold: Float,
        punctuationConfidenceFactor: Float = 1.0f,
    ): RecognizedLine {
        val adjusted = if (punctuationConfidenceFactor == 1.0f) {
            candidates
        } else {
            candidates.map { candidate ->
                if (isPunctuation(candidate.char)) {
                    candidate.copy(confidence = candidate.confidence * punctuationConfidenceFactor)
                } else {
                    candidate
                }
            }
        }
        val accepted = nonMaximumSuppression(adjusted, overlapThreshold).sortedBy { it.intervalStart }
        val text = accepted.joinToString("") { it.char.toString() }
        return fixSwappedPairs(text, accepted)
    }

    /** Plans the recognition segments of one vertical box (optionally split). */
    fun planVerticalSegments(boxTop: Int, boxBottom: Int, boxWidth: Int): List<VerticalSegment> {
        if (boxWidth <= 0) return emptyList()
        val scale = INPUT_VERTICAL_WIDTH.toDouble() / boxWidth
        val scaledFullHeight = (boxBottom - boxTop) * scale

        val maxContentHeight: Int
        val segmentHeightOriginal: Double
        val starts: MutableList<Double>
        if (scaledFullHeight > INPUT_VERTICAL_HEIGHT) {
            maxContentHeight = VERTICAL_MAX_CONTENT_HEIGHT
            segmentHeightOriginal = VERTICAL_MAX_CONTENT_HEIGHT / scale
            val stride = (VERTICAL_MAX_CONTENT_HEIGHT - VERTICAL_OVERLAP_PX) / scale
            starts = ArrayList()
            var current = boxTop.toDouble()
            while (current + segmentHeightOriginal < boxBottom) {
                starts.add(current)
                current += stride
            }
            val lastStart = boxBottom - segmentHeightOriginal
            if (starts.isEmpty() || lastStart > starts.last() + 1.0) starts.add(lastStart)
        } else {
            maxContentHeight = INPUT_VERTICAL_HEIGHT
            segmentHeightOriginal = (boxBottom - boxTop).toDouble()
            starts = arrayListOf(boxTop.toDouble())
        }

        val segments = ArrayList<VerticalSegment>()
        for (start in starts) {
            val top = Math.round(start).toInt()
            val bottom = minOf(Math.round(start + segmentHeightOriginal).toInt(), boxBottom)
            val segmentHeight = bottom - top
            if (segmentHeight <= 0) continue
            val contentHeight = minOf(Math.round(segmentHeight * scale).toInt(), maxContentHeight)
            segments.add(VerticalSegment(top, bottom, contentHeight))
        }
        return segments
    }

    fun isPunctuation(char: Char): Boolean = Character.getType(char) in PUNCTUATION_TYPES

    fun fixSwappedPairs(text: String, chars: List<CharacterCandidate>): RecognizedLine {
        var workingText = text
        val workingChars = chars.toMutableList()
        for ((wrong, correct) in SWAPPED_PAIRS) {
            val index = workingText.indexOf(wrong)
            if (index != -1 && index + 1 < workingChars.size) {
                workingText = workingText.substring(0, index) + correct + workingText.substring(index + 2)
                val first = workingChars[index]
                workingChars[index] = workingChars[index + 1]
                workingChars[index + 1] = first
            }
        }
        return RecognizedLine(workingText, workingChars)
    }

    private fun nonMaximumSuppression(
        candidates: List<CharacterCandidate>,
        overlapThreshold: Float,
    ): List<CharacterCandidate> {
        val sorted = candidates.sortedByDescending { it.confidence }
        val accepted = ArrayList<CharacterCandidate>()
        for (candidate in sorted) {
            val startC = candidate.intervalStart.toDouble()
            val endC = candidate.intervalEnd.toDouble()
            val lengthC = (endC - startC) + EPSILON
            var overlaps = false
            for (existing in accepted) {
                val startA = existing.intervalStart.toDouble()
                val endA = existing.intervalEnd.toDouble()
                if (startC >= endA || startA >= endC) continue
                val intersection = maxOf(0.0, minOf(endC, endA) - maxOf(startC, startA))
                val lengthA = (endA - startA) + EPSILON
                val minLength = minOf(lengthC, lengthA)
                if (intersection / minLength > overlapThreshold) {
                    overlaps = true
                    break
                }
            }
            if (!overlaps) accepted.add(candidate)
        }
        return accepted
    }

    private fun charOf(code: Int): Char = code.toChar()
}
