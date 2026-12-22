package dev.chaldea.ocr.meiki

import android.graphics.Bitmap
import android.os.CancellationSignal
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrErrorCode
import dev.chaldea.ocr.OcrException
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrLanguageTags
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import dev.chaldea.ocr.throwIfOcrCancelled
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Android [OcrEngine] adapter for the MeikiOCR pipeline
 * (https://github.com/rtr46/meikiocr, Apache-2.0) running on ONNX Runtime.
 *
 * It loads three ONNX models: a text-line detector plus a horizontal and a vertical
 * character recognizer, replicating `meikiocr/ocr.py`'s pre/post-processing. The heavy
 * math lives in [MeikiOcrPostprocessing]; this class only owns the ONNX sessions and
 * the bitmap-to-tensor conversion.
 *
 * Run [recognize] off the main thread. An in-flight ONNX Runtime call cannot be
 * interrupted; cancellation is checked before detection and between recognition batches.
 */
class MeikiOnnxOcrEngine(
    modelFiles: MeikiModelFiles,
    private val numThreads: Int = 2,
    private val detectionConfidenceThreshold: Float = DEFAULT_DETECTION_THRESHOLD,
    private val recognitionConfidenceThreshold: Float = DEFAULT_RECOGNITION_THRESHOLD,
    private val punctuationConfidenceFactor: Float = 1.0f,
    private val maxBatchSize: Int = 4,
) : OcrEngine {

    override val engineId: String = ENGINE_ID

    private val environment: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val detector: OrtSession
    private val horizontalRecognizer: OrtSession
    private val verticalRecognizer: OrtSession
    private var closed = false

    init {
        try {
            modelFiles.validate()
            val options = OrtSession.SessionOptions()
            try {
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                options.setIntraOpNumThreads(numThreads.coerceIn(1, 4))
                detector = environment.createSession(File(modelFiles.directory, DETECTOR_FILE).absolutePath, options)
                horizontalRecognizer =
                    environment.createSession(File(modelFiles.directory, HORIZONTAL_FILE).absolutePath, options)
                verticalRecognizer =
                    environment.createSession(File(modelFiles.directory, VERTICAL_FILE).absolutePath, options)
            } finally {
                options.close()
            }
        } catch (t: Throwable) {
            throw OcrException(
                OcrErrorCode.ENGINE_INITIALIZATION_FAILED,
                "Could not initialize MeikiOCR ONNX sessions. Verify model files.",
                t,
            )
        }
    }

    @Synchronized
    override fun recognize(
        input: OcrInput,
        options: OcrOptions,
        cancellationSignal: CancellationSignal?,
    ): OcrResult {
        if (closed) throw OcrException(OcrErrorCode.ENGINE_CLOSED, "MeikiOCR engine is closed.")
        try {
            throwIfOcrCancelled(cancellationSignal)
            input.requireUsable()
            val started = System.nanoTime()
            val regions = input.acquireCpuBitmap().use { lease ->
                val bitmap = lease.bitmap
                val boxes = detectTextLines(bitmap, cancellationSignal)
                if (boxes.isEmpty()) emptyList() else {
                    recognizeTextLines(bitmap, boxes, cancellationSignal)
                }
            }
            throwIfOcrCancelled(cancellationSignal)
            return OcrResult(
                imageWidth = input.width,
                imageHeight = input.height,
                regions = regions.take(options.maxRegions),
                engineId = engineId,
                processingTimeMillis = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L),
            )
        } catch (e: OcrException) {
            throw e
        } catch (t: Throwable) {
            if (cancellationSignal?.isCanceled == true) {
                throw OcrException(OcrErrorCode.CANCELLED, "MeikiOCR recognition was cancelled.", t)
            }
            throw OcrException(OcrErrorCode.RECOGNITION_FAILED, "MeikiOCR recognition failed.", t)
        }
    }

    private fun detectTextLines(
        bitmap: Bitmap,
        cancellationSignal: CancellationSignal?,
    ): List<MeikiOcrPostprocessing.DetectedBox> {
        val width = bitmap.width
        val height = bitmap.height
        val scale = min(
            MeikiOcrPostprocessing.INPUT_DETECTION_WIDTH.toFloat() / width,
            MeikiOcrPostprocessing.INPUT_DETECTION_HEIGHT.toFloat() / height,
        )
        val resizedWidth = max(1, (width * scale).toInt())
        val resizedHeight = max(1, (height * scale).toInt())
        val resized = if (resizedWidth == width && resizedHeight == height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, resizedWidth, resizedHeight, true)
        }
        val tensor = try {
            nchwBgr(
                resized,
                resizedWidth,
                resizedHeight,
                MeikiOcrPostprocessing.INPUT_DETECTION_WIDTH,
                MeikiOcrPostprocessing.INPUT_DETECTION_HEIGHT,
            )
        } finally {
            if (resized !== bitmap) resized.recycle()
        }
        throwIfOcrCancelled(cancellationSignal)

        val targetWidth = (MeikiOcrPostprocessing.INPUT_DETECTION_WIDTH / scale).toLong()
        val targetHeight = (MeikiOcrPostprocessing.INPUT_DETECTION_HEIGHT / scale).toLong()
        val imagesTensor = OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(tensor),
            longArrayOf(1L, 3L, MeikiOcrPostprocessing.INPUT_DETECTION_HEIGHT.toLong(), MeikiOcrPostprocessing.INPUT_DETECTION_WIDTH.toLong()),
        )
        val sizesTensor = OnnxTensor.createTensor(
            environment,
            LongBuffer.wrap(longArrayOf(targetWidth, targetHeight)),
            longArrayOf(1L, 2L),
        )
        return imagesTensor.use { images ->
            sizesTensor.use { sizes ->
                detector.run(mapOf(INPUT_IMAGES to images, INPUT_TARGET_SIZES to sizes)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val queryBoxes = (result.get(1).value as Array<Array<FloatArray>>)[0]
                    @Suppress("UNCHECKED_CAST")
                    val queryScores = (result.get(2).value as Array<FloatArray>)[0]
                    val flatBoxes = FloatArray(queryBoxes.size * 4)
                    queryBoxes.forEachIndexed { index, quad -> quad.copyInto(flatBoxes, index * 4) }
                    MeikiOcrPostprocessing.postprocessDetection(
                        boxes = flatBoxes,
                        scores = queryScores,
                        queryCount = queryScores.size,
                        imageWidth = width,
                        imageHeight = height,
                        confidenceThreshold = detectionConfidenceThreshold,
                    )
                }
            }
        }
    }

    private fun recognizeTextLines(
        bitmap: Bitmap,
        boxes: List<MeikiOcrPostprocessing.DetectedBox>,
        cancellationSignal: CancellationSignal?,
    ): List<TextRegion> {
        val horizontal = ArrayList<Int>()
        val vertical = ArrayList<Int>()
        boxes.forEachIndexed { index, box ->
            if (box.isVertical) vertical.add(index) else horizontal.add(index)
        }
        val regions = ArrayList<TextRegion>()
        if (horizontal.isNotEmpty()) {
            throwIfOcrCancelled(cancellationSignal)
            regions.addAll(recognizeGroup(bitmap, boxes, horizontal, isVertical = false, cancellationSignal))
        }
        if (vertical.isNotEmpty()) {
            throwIfOcrCancelled(cancellationSignal)
            regions.addAll(recognizeGroup(bitmap, boxes, vertical, isVertical = true, cancellationSignal))
        }
        regions.sortWith(compareBy({ it.bounds.top }, { it.bounds.left }))
        return regions
    }

    private fun recognizeGroup(
        bitmap: Bitmap,
        boxes: List<MeikiOcrPostprocessing.DetectedBox>,
        indices: List<Int>,
        isVertical: Boolean,
        cancellationSignal: CancellationSignal?,
    ): List<TextRegion> {
        val prepared = ArrayList<PreparedCrop>()
        for (index in indices) {
            val box = boxes[index]
            if (box.width <= 0 || box.height <= 0) continue
            if (isVertical) {
                val segments = MeikiOcrPostprocessing.planVerticalSegments(box.top, box.bottom, box.width)
                for ((segmentIndex, segment) in segments.withIndex()) {
                    val segmentHeight = (segment.bottom - segment.top).coerceAtLeast(1)
                    val contentHeight = segment.contentHeight.coerceAtLeast(1)
                    val cropBitmap = Bitmap.createBitmap(bitmap, box.left, segment.top, box.width, segmentHeight)
                    val resized = Bitmap.createScaledBitmap(
                        cropBitmap, MeikiOcrPostprocessing.INPUT_VERTICAL_WIDTH, contentHeight, true,
                    )
                    cropBitmap.recycle()
                    val tensor = try {
                        nchwBgr(
                            resized,
                            MeikiOcrPostprocessing.INPUT_VERTICAL_WIDTH,
                            contentHeight,
                            MeikiOcrPostprocessing.INPUT_VERTICAL_WIDTH,
                            MeikiOcrPostprocessing.INPUT_VERTICAL_HEIGHT,
                        )
                    } finally {
                        resized.recycle()
                    }
                    prepared.add(
                        PreparedCrop(
                            index = index,
                            crop = MeikiOcrPostprocessing.CropMetadata(
                                left = box.left,
                                top = segment.top,
                                right = box.right,
                                bottom = segment.bottom,
                                effectiveWidth = MeikiOcrPostprocessing.INPUT_VERTICAL_WIDTH,
                                effectiveHeight = contentHeight,
                                segmentIndex = segmentIndex,
                            ),
                            tensor = tensor,
                        ),
                    )
                }
            } else {
                val scale = MeikiOcrPostprocessing.INPUT_RECOGNITION_HEIGHT.toFloat() / box.height
                var newHeight = MeikiOcrPostprocessing.INPUT_RECOGNITION_HEIGHT
                var newWidth = (box.width * scale).roundToInt().coerceAtLeast(1)
                if (newWidth > MeikiOcrPostprocessing.INPUT_RECOGNITION_WIDTH) {
                    val widthScale = MeikiOcrPostprocessing.INPUT_RECOGNITION_WIDTH.toFloat() / newWidth
                    newWidth = MeikiOcrPostprocessing.INPUT_RECOGNITION_WIDTH
                    newHeight = (newHeight * widthScale).roundToInt().coerceAtLeast(1)
                }
                val cropBitmap = Bitmap.createBitmap(bitmap, box.left, box.top, box.width, box.height)
                val resized = Bitmap.createScaledBitmap(cropBitmap, newWidth, newHeight, true)
                cropBitmap.recycle()
                val tensor = try {
                    nchwBgr(
                        resized,
                        newWidth,
                        newHeight,
                        MeikiOcrPostprocessing.INPUT_RECOGNITION_WIDTH,
                        MeikiOcrPostprocessing.INPUT_RECOGNITION_HEIGHT,
                    )
                } finally {
                    resized.recycle()
                }
                prepared.add(
                    PreparedCrop(
                        index = index,
                        crop = MeikiOcrPostprocessing.CropMetadata(
                            left = box.left,
                            top = box.top,
                            right = box.right,
                            bottom = box.bottom,
                            effectiveWidth = newWidth,
                            effectiveHeight = newHeight,
                        ),
                        tensor = tensor,
                    ),
                )
            }
        }
        if (prepared.isEmpty()) return emptyList()

        val session = if (isVertical) verticalRecognizer else horizontalRecognizer
        val targetWidth = if (isVertical) MeikiOcrPostprocessing.INPUT_VERTICAL_WIDTH else MeikiOcrPostprocessing.INPUT_RECOGNITION_WIDTH
        val targetHeight = if (isVertical) MeikiOcrPostprocessing.INPUT_VERTICAL_HEIGHT else MeikiOcrPostprocessing.INPUT_RECOGNITION_HEIGHT
        val overlapThreshold = if (isVertical) MeikiOcrPostprocessing.Y_OVERLAP_THRESHOLD else MeikiOcrPostprocessing.X_OVERLAP_THRESHOLD
        val candidatesByIndex = LinkedHashMap<Int, MutableList<MeikiOcrPostprocessing.CharacterCandidate>>()

        val elementsPerCrop = 3 * targetWidth * targetHeight
        var offset = 0
        while (offset < prepared.size) {
            throwIfOcrCancelled(cancellationSignal)
            val batch = prepared.subList(offset, min(offset + maxBatchSize, prepared.size))
            offset += maxBatchSize
            val batchData = FloatArray(elementsPerCrop * batch.size)
            batch.forEachIndexed { position, item -> item.tensor.copyInto(batchData, position * elementsPerCrop) }
            val sizes = LongArray(batch.size * 2)
            for (position in batch.indices) {
                sizes[position * 2] = targetWidth.toLong()
                sizes[position * 2 + 1] = targetHeight.toLong()
            }
            val imagesTensor = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(batchData),
                longArrayOf(batch.size.toLong(), 3L, targetHeight.toLong(), targetWidth.toLong()),
            )
            val sizesTensor = OnnxTensor.createTensor(
                environment,
                LongBuffer.wrap(sizes),
                longArrayOf(batch.size.toLong(), 2L),
            )
            imagesTensor.use { images ->
                sizesTensor.use { sizeTensor ->
                    session.run(mapOf(INPUT_IMAGES to images, INPUT_TARGET_SIZES to sizeTensor)).use { result ->
                        @Suppress("UNCHECKED_CAST")
                        val codes = result.get(0).value as Array<IntArray>
                        @Suppress("UNCHECKED_CAST")
                        val boxesOut = result.get(1).value as Array<Array<FloatArray>>
                        @Suppress("UNCHECKED_CAST")
                        val scoresOut = result.get(2).value as Array<FloatArray>
                        for (position in batch.indices) {
                            val item = batch[position]
                            val charCount = codes[position].size
                            val flatBoxes = FloatArray(charCount * 4)
                            boxesOut[position].forEachIndexed { char, quad -> quad.copyInto(flatBoxes, char * 4) }
                            val mapped = if (isVertical) {
                                MeikiOcrPostprocessing.mapVerticalCandidates(
                                    codes[position], flatBoxes, scoresOut[position], charCount, item.crop, recognitionConfidenceThreshold,
                                )
                            } else {
                                MeikiOcrPostprocessing.mapHorizontalCandidates(
                                    codes[position], flatBoxes, scoresOut[position], charCount, item.crop, recognitionConfidenceThreshold,
                                )
                            }
                            candidatesByIndex.getOrPut(item.index) { ArrayList() }.addAll(mapped)
                        }
                    }
                }
            }
        }

        val regions = ArrayList<TextRegion>()
        for ((index, candidates) in candidatesByIndex) {
            val line = MeikiOcrPostprocessing.finalizeLine(candidates, overlapThreshold, punctuationConfidenceFactor)
            if (line.text.isBlank()) continue
            val box = boxes[index]
            val left = box.left.coerceIn(0, bitmap.width)
            val top = box.top.coerceIn(0, bitmap.height)
            val right = box.right.coerceIn(0, bitmap.width)
            val bottom = box.bottom.coerceIn(0, bitmap.height)
            if (right <= left || bottom <= top) continue
            val confidence = line.chars.map { it.confidence }.average().toFloat()
            regions.add(
                TextRegion(
                    text = line.text,
                    bounds = TextBounds(left, top, right, bottom),
                    confidence = confidence.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
                    languageTag = OcrLanguageTags.JAPANESE,
                ),
            )
        }
        return regions
    }

    /**
     * Converts a (already resized) content bitmap to a planar NCHW BGR float tensor
     * normalized to [0, 1], zero-padded to the canvas size. MeikiOCR's models expect
     * OpenCV's BGR channel order.
     */
    private fun nchwBgr(
        content: Bitmap,
        contentWidth: Int,
        contentHeight: Int,
        canvasWidth: Int,
        canvasHeight: Int,
    ): FloatArray {
        val planeSize = canvasWidth * canvasHeight
        val data = FloatArray(3 * planeSize)
        val pixels = IntArray(contentWidth * contentHeight)
        content.getPixels(pixels, 0, contentWidth, 0, 0, contentWidth, contentHeight)
        for (y in 0 until contentHeight) {
            val contentRow = y * contentWidth
            val canvasRow = y * canvasWidth
            for (x in 0 until contentWidth) {
                val color = pixels[contentRow + x]
                val index = canvasRow + x
                data[index] = (color and 0xFF) / 255f
                data[planeSize + index] = ((color shr 8) and 0xFF) / 255f
                data[2 * planeSize + index] = ((color shr 16) and 0xFF) / 255f
            }
        }
        return data
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { detector.close() }
        runCatching { horizontalRecognizer.close() }
        runCatching { verticalRecognizer.close() }
    }

    private class PreparedCrop(
        val index: Int,
        val crop: MeikiOcrPostprocessing.CropMetadata,
        val tensor: FloatArray,
    )

    companion object {
        const val ENGINE_ID = "meiki-ocr-onnx-android-v0"
        const val DEFAULT_DETECTION_THRESHOLD = 0.5f
        const val DEFAULT_RECOGNITION_THRESHOLD = 0.1f
        private const val INPUT_IMAGES = "images"
        private const val INPUT_TARGET_SIZES = "orig_target_sizes"
        private const val DETECTOR_FILE = "det.onnx"
        private const val HORIZONTAL_FILE = "rec.onnx"
        private const val VERTICAL_FILE = "vrec.onnx"
    }
}
