package com.sebinis2011.chaldeatranslator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Experimental horizontal-only Meiki MNN inference adapter.
 *
 * Pre/post-processing follows rtr46/meikiocr/ocr.py. The pinned MNN package
 * contains only the detector and horizontal reader, so vertical detections
 * are reported as unsupported instead of being sent to the wrong reader.
 */
internal object MeikiMnnOcrEngine {
    data class RecognizedLine(val text: String, val bounds: Rect)

    data class Result(
        val lines: List<RecognizedLine>,
        val latencyMs: Long,
        val detectedLines: Int,
        val verticalUnsupported: Int,
    )

    private data class TextBox(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val score: Double)
    private data class CharacterCandidate(val text: String, val confidence: Double, val x1: Double, val x2: Double)

    private const val DET_WIDTH = 960
    private const val DET_HEIGHT = 544
    private const val REC_WIDTH = 960
    private const val REC_HEIGHT = 32
    private const val DET_THRESHOLD = 0.5
    private const val REC_THRESHOLD = 0.1
    private const val OVERLAP_THRESHOLD = 0.3

    private val swappedPairs = mapOf(
        "儡傀" to "傀儡", "談冗" to "冗談", "汰淘" to "淘汰", "沱滂" to "滂沱",
        "攣痙" to "痙攣", "酊酩" to "酩酊", "麭麺" to "麺麭", "哭慟" to "慟哭",
    )

    suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        pinnedModels: MeikiMnnRuntime.ModelFiles? = null,
    ): Result = withContext(Dispatchers.Default) {
        val models = pinnedModels ?: MeikiMnnRuntime.ensureModels(context)
        // Exclude first-run network download and SHA verification from OCR latency.
        val started = System.nanoTime()
        val sourceWidth = bitmap.width
        val sourceHeight = bitmap.height
        require(sourceWidth > 0 && sourceHeight > 0) { "Empty FGO screenshot" }

        val scale = min(DET_WIDTH.toDouble() / sourceWidth, DET_HEIGHT.toDouble() / sourceHeight)
        val resizedWidth = (sourceWidth * scale).toInt().coerceAtLeast(1)
        val resizedHeight = (sourceHeight * scale).toInt().coerceAtLeast(1)
        val detectorInput = makeNchwBgrTensor(bitmap, resizedWidth, resizedHeight, DET_WIDTH, DET_HEIGHT)
        val targetSizes = intArrayOf((DET_WIDTH / scale).toInt(), (DET_HEIGHT / scale).toInt())
        val detectorOutputs = MeikiMnnRuntime.infer(models.detector, detectorInput, targetSizes)
        val boxes = parseDetections(detectorOutputs, sourceWidth, sourceHeight)

        val lines = ArrayList<RecognizedLine>()
        var verticalUnsupported = 0
        for (box in boxes) {
            val width = box.x2 - box.x1
            val height = box.y2 - box.y1
            if (width <= 0 || height <= 0) continue
            if (height > width) {
                verticalUnsupported++
                continue
            }

            val crop = Bitmap.createBitmap(bitmap, box.x1, box.y1, width, height)
            try {
                val readerInput = makeReaderTensor(crop)
                val readerOutputs = MeikiMnnRuntime.infer(
                    models.horizontalReader,
                    readerInput.first,
                    intArrayOf(REC_WIDTH, REC_HEIGHT),
                )
                val recognized = decodeHorizontal(readerOutputs, width, height, readerInput.second)
                if (recognized.isNotEmpty()) lines += RecognizedLine(recognized, Rect(box.x1, box.y1, box.x2, box.y2))
            } finally {
                crop.recycle()
            }
        }
        Result(
            lines = lines,
            latencyMs = (System.nanoTime() - started) / 1_000_000L,
            detectedLines = boxes.size,
            verticalUnsupported = verticalUnsupported,
        )
    }

    private fun parseDetections(outputs: JSONObject, imageWidth: Int, imageHeight: Int): List<TextBox> {
        val boxes = outputs.getJSONArray("boxes")
        val scores = outputs.getJSONArray("scores")
        val result = ArrayList<TextBox>()
        val count = min(scores.length(), boxes.length() / 4)
        for (index in 0 until count) {
            val score = scores.getDouble(index)
            if (score <= DET_THRESHOLD) continue
            val offset = index * 4
            val x1 = boxes.getDouble(offset).toInt().coerceIn(0, imageWidth)
            val y1 = boxes.getDouble(offset + 1).toInt().coerceIn(0, imageHeight)
            val x2 = boxes.getDouble(offset + 2).toInt().coerceIn(0, imageWidth)
            val y2 = boxes.getDouble(offset + 3).toInt().coerceIn(0, imageHeight)
            if (x2 > x1 && y2 > y1) result += TextBox(x1, y1, x2, y2, score)
        }
        return result.sortedBy { it.y1 }
    }

    /** Returns the input tensor and effective content width after aspect-preserving resize. */
    private fun makeReaderTensor(crop: Bitmap): Pair<FloatArray, Int> {
        var outputHeight = REC_HEIGHT
        var scale = REC_HEIGHT.toDouble() / crop.height
        var outputWidth = (crop.width * scale).roundToInt().coerceAtLeast(1)
        if (outputWidth > REC_WIDTH) {
            val widthScale = REC_WIDTH.toDouble() / outputWidth
            outputWidth = REC_WIDTH
            outputHeight = (outputHeight * widthScale).roundToInt().coerceAtLeast(1)
        }
        return makeNchwBgrTensor(crop, outputWidth, outputHeight, REC_WIDTH, REC_HEIGHT) to outputWidth
    }

    /**
     * OpenCV-compatible half-pixel bilinear resize, BGR / 255, NCHW,
     * zero-padded at bottom and right as in the upstream Meiki pipeline.
     */
    private fun makeNchwBgrTensor(
        source: Bitmap,
        contentWidth: Int,
        contentHeight: Int,
        tensorWidth: Int,
        tensorHeight: Int,
    ): FloatArray {
        val srcWidth = source.width
        val srcHeight = source.height
        val pixels = IntArray(srcWidth * srcHeight)
        source.getPixels(pixels, 0, srcWidth, 0, 0, srcWidth, srcHeight)
        val planeSize = tensorWidth * tensorHeight
        val tensor = FloatArray(planeSize * 3)

        for (y in 0 until contentHeight) {
            val sourceY = ((y + 0.5) * srcHeight / contentHeight - 0.5).coerceIn(0.0, (srcHeight - 1).toDouble())
            val y0 = floor(sourceY).toInt()
            val y1 = min(y0 + 1, srcHeight - 1)
            val wy = sourceY - y0
            for (x in 0 until contentWidth) {
                val sourceX = ((x + 0.5) * srcWidth / contentWidth - 0.5).coerceIn(0.0, (srcWidth - 1).toDouble())
                val x0 = floor(sourceX).toInt()
                val x1 = min(x0 + 1, srcWidth - 1)
                val wx = sourceX - x0
                val p00 = pixels[y0 * srcWidth + x0]
                val p01 = pixels[y0 * srcWidth + x1]
                val p10 = pixels[y1 * srcWidth + x0]
                val p11 = pixels[y1 * srcWidth + x1]
                val index = y * tensorWidth + x
                for (channel in 0..2) {
                    val shift = when (channel) { 0 -> 0; 1 -> 8; else -> 16 }
                    val v00 = ((p00 shr shift) and 0xff).toDouble()
                    val v01 = ((p01 shr shift) and 0xff).toDouble()
                    val v10 = ((p10 shr shift) and 0xff).toDouble()
                    val v11 = ((p11 shr shift) and 0xff).toDouble()
                    val top = v00 + (v01 - v00) * wx
                    val bottom = v10 + (v11 - v10) * wx
                    val value = (top + (bottom - top) * wy) / 255.0
                    // Android pixels are ARGB; shifts 0, 8, 16 extract B, G, R.
                    // Keep the model's required BGR channel order in NCHW.
                    tensor[channel * planeSize + index] = value.toFloat()
                }
            }
        }
        return tensor
    }

    private fun decodeHorizontal(
        outputs: JSONObject,
        cropWidth: Int,
        cropHeight: Int,
        effectiveWidth: Int,
    ): String {
        val codes = outputs.getJSONArray("char_codes")
        val boxes = outputs.getJSONArray("boxes")
        val scores = outputs.getJSONArray("scores")
        val count = min(codes.length(), min(scores.length(), boxes.length() / 4))
        val candidates = ArrayList<CharacterCandidate>()
        for (index in 0 until count) {
            val confidence = scores.getDouble(index)
            if (confidence < REC_THRESHOLD) continue
            val offset = index * 4
            var x1 = boxes.getDouble(offset)
            var x2 = boxes.getDouble(offset + 2)
            if (x1 >= effectiveWidth) continue
            x1 = x1.coerceIn(0.0, effectiveWidth.toDouble())
            x2 = x2.coerceIn(0.0, effectiveWidth.toDouble())
            val codePoint = codes.getInt(index)
            if (!Character.isValidCodePoint(codePoint) || codePoint == 0) continue
            val charText = String(Character.toChars(codePoint))
            candidates += CharacterCandidate(
                text = charText,
                confidence = confidence,
                x1 = (x1 / effectiveWidth) * cropWidth,
                x2 = (x2 / effectiveWidth) * cropWidth,
            )
        }

        candidates.sortByDescending { it.confidence }
        val accepted = ArrayList<CharacterCandidate>()
        for (candidate in candidates) {
            val candidateWidth = (candidate.x2 - candidate.x1).coerceAtLeast(0.000001)
            val overlaps = accepted.any { existing ->
                val overlap = max(0.0, min(candidate.x2, existing.x2) - max(candidate.x1, existing.x1))
                val existingWidth = (existing.x2 - existing.x1).coerceAtLeast(0.000001)
                overlap / min(candidateWidth, existingWidth) > OVERLAP_THRESHOLD
            }
            if (!overlaps) accepted += candidate
        }
        accepted.sortBy { it.x1 }
        var text = accepted.joinToString("") { it.text }
        for ((wrong, correct) in swappedPairs) {
            val index = text.indexOf(wrong)
            if (index >= 0) text = text.replaceRange(index, index + wrong.length, correct)
        }
        return text
    }
}
