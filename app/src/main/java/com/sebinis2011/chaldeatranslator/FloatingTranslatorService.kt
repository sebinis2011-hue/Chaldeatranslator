package com.sebinis2011.chaldeatranslator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.util.LruCache
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.BitmapDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult
import com.sebinis2011.chaldeatranslator.capture.FrameChangeGate
import com.sebinis2011.chaldeatranslator.ocr.DialogueBlockAssembler
import com.sebinis2011.chaldeatranslator.ocr.GameTextKind
import com.sebinis2011.chaldeatranslator.ocr.GameTextLayout
import com.sebinis2011.chaldeatranslator.ocr.ScreenCoordinateMapper
import com.sebinis2011.chaldeatranslator.ocr.TextBackgroundRestorer
import dev.chaldea.ocr.paddle.PaddleOcrEngine
import com.sebinis2011.chaldeatranslator.translation.GlossaryLoader
import com.sebinis2011.chaldeatranslator.translation.TranslationInput
import com.sebinis2011.chaldeatranslator.translation.TranslationPipeline
import com.sebinis2011.chaldeatranslator.diagnostics.DiagnosticLog
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CaptureFrame(
    val bitmap: Bitmap,
    val roiLeft: Int,
    val roiTop: Int,
    val screenWidth: Int,
    val screenHeight: Int,
)

private data class DetectedTextBlock(
    val text: String,
    val bounds: Rect,
    val backgroundColor: Int,
    val roiBounds: Rect,
    val backgroundPatch: Bitmap? = null,
)

/**
 * Continuous on-device FGO translator.
 *
 * Each OCR block is translated independently and rendered over its source
 * coordinates. A small touchable bubble is kept separate from the
 * non-touchable translation layer so the game remains fully interactive.
 */
class FloatingTranslatorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ocrBusy = AtomicBoolean(false)
    private val translationBusy = AtomicBoolean(false)
    private val translationCache = object : LruCache<String, String>(128) {}
    private val captureEnabled = AtomicBoolean(false)
    private val cleanCapturePending = AtomicBoolean(false)
    private val cleanCaptureRequesting = AtomicBoolean(false)
    private val frameChangeGate = FrameChangeGate()
    @Volatile private var paddleEngine: PaddleOcrEngine? = null
    @Volatile private var cachedTranslationPipeline: TranslationPipeline? = null

    private lateinit var windowManager: WindowManager
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var translationLayer: FrameLayout? = null
    private var controlBubble: TextView? = null
    private val translatedViews = mutableMapOf<Int, TextView>()
    private val translatedViewBounds = mutableMapOf<Int, Rect>()
    private val translatedBackgrounds = mutableMapOf<Int, Bitmap>()
    @Volatile private var overlayBoundsSnapshot: List<Rect> = emptyList()
    @Volatile private var translatedOverlayVisible = false
    private var screenWidth = 0
    private var screenHeight = 0
    private var densityDpi = 0
    private var lastFrameAt = 0L
    private var lastCaptureJournalAt = 0L
    private var candidateFingerprint = ""
    private var candidateCount = 0
    private var candidateBlocks: List<DetectedTextBlock> = emptyList()
    @Volatile private var lastTranslatedFingerprint = ""
    @Volatile private var pendingTranslation: List<DetectedTextBlock>? = null
    @Volatile private var sourceMode = SOURCE_AUTO
    @Volatile private var overlayGeneration = 0

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        workerThread = HandlerThread("ChaldeaContinuousCapture").apply { start() }
        worker = Handler(workerThread.looper)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode == 0 || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            startProjection()
            showOverlay()
            ensureModelReady()
        } catch (error: Exception) {
            recordDiagnostic("No se pudo iniciar la captura: ${error.message ?: error.javaClass.simpleName}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("ChaldeaTranslator activo")
            .setContentText("Traducción superpuesta · procesamiento local")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startProjection() {
        val metrics = resources.displayMetrics
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Maximum window metrics match the full display capture more reliably
            // than the current app-window metrics on Android 11+.
            val bounds = windowManager.maximumWindowMetrics.bounds
            screenWidth = bounds.width()
            screenHeight = bounds.height()
        } else {
            screenWidth = metrics.widthPixels
            screenHeight = metrics.heightPixels
        }
        densityDpi = metrics.densityDpi
        require(screenWidth > 0 && screenHeight > 0 && densityDpi > 0) {
            "Dimensiones de pantalla inválidas."
        }
        projection?.registerCallback(projectionCallback, worker)
        imageReader = createImageReader(screenWidth, screenHeight)
        virtualDisplay = projection?.createVirtualDisplay(
            "ChaldeaContinuousTranslator",
            screenWidth,
            screenHeight,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            worker
        )
    }

    private fun createImageReader(width: Int, height: Int): ImageReader =
        ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).also { reader ->
            reader.setOnImageAvailableListener({ source -> consumeLatestFrame(source) }, worker)
        }

    private fun consumeLatestFrame(source: ImageReader) {
        if (!captureEnabled.get()) {
            source.acquireLatestImage()?.close()
            return
        }
        var image: Image? = null
        var frame: CaptureFrame? = null
        var claimedOcrSlot = false
        var restoreOverlay = false
        try {
            image = source.acquireLatestImage() ?: return
            val now = SystemClock.elapsedRealtime()
            if (now - lastCaptureJournalAt >= 5000L) {
                lastCaptureJournalAt = now
                DiagnosticLog.record(this, "CAPTURE", "Captura recibiendo fotogramas.", details = "${image.width}x${image.height}; intervalo objetivo=${FRAME_INTERVAL_MS}ms")
            }
            val cleanCapture = cleanCapturePending.get()
            if (!cleanCapture && now - lastFrameAt < FRAME_INTERVAL_MS) return
            if (!ocrBusy.compareAndSet(false, true)) return
            claimedOcrSlot = true

            val roiLeft = image.width / 10
            val roiTop = (image.height * ROI_TOP_RATIO).toInt().coerceIn(0, image.height - 1)
            val roiWidth = (image.width - roiLeft * 2).coerceAtLeast(1)
            val roiHeight = (image.height - roiTop).coerceAtLeast(1)
            lastFrameAt = now

            if (cleanCapture) {
                // The previous translation can hide the next Japanese line. Hide our
                // own layer for exactly one captured frame, OCR the real game pixels,
                // then restore the overlay while translation runs in the background.
                cleanCapturePending.set(false)
                restoreOverlay = true
                frameChangeGate.reset()
                val samples = sampleRoiLuminance(
                    image, roiLeft, roiTop, roiWidth, roiHeight, emptyList()
                )
                frameChangeGate.shouldProcess(roiWidth, roiHeight, samples)
                val candidate = imageToRoiFrame(image, roiLeft, roiTop, roiWidth, roiHeight)
                frame = candidate
                runOcr(candidate, ignoreOverlayRects = true)
                frame = null
                claimedOcrSlot = false
                return
            }

            val samples = sampleRoiLuminance(
                image, roiLeft, roiTop, roiWidth, roiHeight, overlayBoundsSnapshot
            )
            if (!frameChangeGate.shouldProcess(roiWidth, roiHeight, samples)) {
                DiagnosticLog.record(this, "FRAME_GATE", "Fotograma ignorado porque no cambió lo suficiente.", details = "ROI=" + roiWidth + "x" + roiHeight)
                ocrBusy.set(false)
                claimedOcrSlot = false
                return
            }

            if (translatedOverlayVisible) {
                // Never OCR a frame containing our own translated text: it can be
                // mistaken for game text and either erase the overlay or hide half
                // of the next sentence. Request one clean frame instead.
                ocrBusy.set(false)
                claimedOcrSlot = false
                DiagnosticLog.record(this, "CLEAN_CAPTURE", "Se solicitó un fotograma limpio para evitar realimentación del overlay.")
                requestCleanFrameCapture()
                return
            }

            val candidate = imageToRoiFrame(image, roiLeft, roiTop, roiWidth, roiHeight)
            frame = candidate
            runOcr(candidate, ignoreOverlayRects = false)
            frame = null
            claimedOcrSlot = false
        } catch (error: Exception) {
            DiagnosticLog.record(this, "CAPTURE_FRAME_ERROR", "Falló el procesamiento de un fotograma.", level = "ERROR", details = error.javaClass.name + ": " + (error.message ?: "sin detalle"))
            frame?.bitmap?.recycle()
            if (claimedOcrSlot) ocrBusy.set(false)
            // A single damaged frame must not terminate the capture session.
        } finally {
            image?.close()
            if (restoreOverlay) restoreOverlayAfterCleanCapture()
        }
    }

    private fun requestCleanFrameCapture() {
        if (!translatedOverlayVisible || !cleanCaptureRequesting.compareAndSet(false, true)) return
        scope.launch(Dispatchers.Main.immediate) {
            if (!translatedOverlayVisible) {
                cleanCaptureRequesting.set(false)
                return@launch
            }
            translationLayer?.visibility = android.view.View.INVISIBLE
            controlBubble?.visibility = android.view.View.INVISIBLE
            cleanCaptureRequesting.set(false)
            // Let the compositor publish a frame after the visibility change before
            // arming capture, otherwise ImageReader may hand us the previous frame.
            worker.postDelayed({
                cleanCapturePending.set(true)
                // If MediaProjection stops delivering frames, never leave controls hidden.
                worker.postDelayed({
                    if (cleanCapturePending.compareAndSet(true, false)) {
                        restoreOverlayAfterCleanCapture()
                    }
                }, CLEAN_CAPTURE_TIMEOUT_MS)
            }, CLEAN_CAPTURE_SETTLE_MS)
        }
    }

    private fun restoreOverlayAfterCleanCapture() {
        scope.launch(Dispatchers.Main.immediate) {
            translationLayer?.visibility = android.view.View.VISIBLE
            controlBubble?.visibility = android.view.View.VISIBLE
            refreshOverlayBounds()
        }
    }

    /** Copies only the lower dialogue ROI, not the full display bitmap. */
    private fun imageToRoiFrame(
        image: Image,
        roiLeft: Int,
        roiTop: Int,
        roiWidth: Int,
        roiHeight: Int,
    ): CaptureFrame {
        val plane = image.planes.firstOrNull() ?: error("La captura no contiene un plano de imagen.")
        val pixels = IntArray(roiWidth * roiHeight)
        val buffer = plane.buffer
        val base = buffer.position()
        for (y in 0 until roiHeight) {
            var sourceIndex = base + (roiTop + y) * plane.rowStride + roiLeft * plane.pixelStride
            val targetIndex = y * roiWidth
            for (x in 0 until roiWidth) {
                val red = buffer.get(sourceIndex).toInt() and 0xff
                val green = buffer.get(sourceIndex + 1).toInt() and 0xff
                val blue = buffer.get(sourceIndex + 2).toInt() and 0xff
                val alpha = buffer.get(sourceIndex + 3).toInt() and 0xff
                pixels[targetIndex + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
                sourceIndex += plane.pixelStride
            }
        }
        return CaptureFrame(
            bitmap = Bitmap.createBitmap(pixels, roiWidth, roiHeight, Bitmap.Config.ARGB_8888),
            roiLeft = roiLeft,
            roiTop = roiTop,
            screenWidth = image.width,
            screenHeight = image.height,
        )
    }

    private fun sampleRoiLuminance(
        image: Image,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        excludedRects: List<Rect>,
    ): IntArray {
        val plane = image.planes.first()
        val buffer = plane.buffer
        val base = buffer.position()
        // -1 marks samples hidden by our own overlay. FrameChangeGate ignores
        // these positions, preventing translated pixels from feeding back into OCR.
        val samples = IntArray(SAMPLE_COLUMNS * SAMPLE_ROWS) { -1 }
        for (row in 0 until SAMPLE_ROWS) {
            val y = top + ((row + 0.5f) * height / SAMPLE_ROWS).toInt().coerceAtMost(height - 1)
            for (column in 0 until SAMPLE_COLUMNS) {
                val x = left + ((column + 0.5f) * width / SAMPLE_COLUMNS).toInt().coerceAtMost(width - 1)
                val sampleBounds = Rect(x - 2, y - 2, x + 3, y + 3).apply {
                    intersect(Rect(left, top, left + width, top + height))
                }
                // Reject the whole 5x5 sample if any part is covered by our overlay.
                // This avoids dozens of rectangle checks per pixel on every probe.
                if (excludedRects.any { Rect.intersects(it, sampleBounds) }) continue
                var luminanceSum = 0
                var sampleCount = 0
                for (dy in -2..2) {
                    val sampleY = (y + dy).coerceIn(top, top + height - 1)
                    for (dx in -2..2) {
                        val sampleX = (x + dx).coerceIn(left, left + width - 1)
                        val index = base + sampleY * plane.rowStride + sampleX * plane.pixelStride
                        val red = buffer.get(index).toInt() and 0xff
                        val green = buffer.get(index + 1).toInt() and 0xff
                        val blue = buffer.get(index + 2).toInt() and 0xff
                        luminanceSum += (77 * red + 150 * green + 29 * blue) shr 8
                        sampleCount++
                    }
                }
                if (sampleCount > 0) {
                    samples[row * SAMPLE_COLUMNS + column] = luminanceSum / sampleCount
                }
            }
        }
        return samples
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            DiagnosticLog.record(this@FloatingTranslatorService, "PROJECTION_STOP", "Android detuvo la sesión de captura.", level = "WARN")
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (Build.VERSION.SDK_INT < 34 || width <= 0 || height <= 0) return
            worker.post {
                if (width == screenWidth && height == screenHeight) return@post
                try {
                    DiagnosticLog.record(this@FloatingTranslatorService, "CAPTURE_RESIZE", "Android cambió el tamaño del contenido capturado.", details = width.toString() + "x" + height)
                    val replacement = createImageReader(width, height)
                    virtualDisplay?.resize(width, height, densityDpi)
                    virtualDisplay?.setSurface(replacement.surface)
                    val previous = imageReader
                    imageReader = replacement
                    previous?.setOnImageAvailableListener(null, null)
                    previous?.close()
                    screenWidth = width
                    screenHeight = height
                    frameChangeGate.reset()
                    candidateFingerprint = ""
                    candidateCount = 0
                } catch (error: Exception) {
                    DiagnosticLog.record(this@FloatingTranslatorService, "CAPTURE_RESIZE_ERROR", "Falló el ajuste de la superficie de captura.", level = "ERROR", details = error.javaClass.name + ": " + (error.message ?: "sin detalle"))
                    stopSelf()
                }
            }
        }
    }

    private fun runOcr(frame: CaptureFrame, ignoreOverlayRects: Boolean) {
        val engine = paddleEngine
        if (engine == null) {
            DiagnosticLog.record(this, "OCR_ENGINE_MISSING", "El motor OCR no está inicializado.", level = "ERROR")
            frame.bitmap.recycle()
            ocrBusy.set(false)
            return
        }
        scope.launch(Dispatchers.Default) {
            try {
                DiagnosticLog.record(this@FloatingTranslatorService, "OCR_START", "Ejecutando reconocimiento japonés.", details = "ROI=${frame.bitmap.width}x${frame.bitmap.height}; idioma=ja")
                val ocrStartedAt = SystemClock.elapsedRealtime()
                val result = engine.recognize(
                    OcrInput(frame.bitmap),
                    OcrOptions(
                        languageTags = listOf("ja"),
                        maxRegions = MAX_BLOCKS_PER_FRAME,
                        writingDirection = dev.chaldea.ocr.OcrWritingDirection.AUTO,
                    )
                )
                val blocks = extractScreenBlocks(result, frame, ignoreOverlayRects)
                val recognizedText = blocks.joinToString("") { it.text }
                val kanaCount = recognizedText.count { it in '\u3040'..'\u30ff' }
                val kanjiCount = recognizedText.count { it in '\u4e00'..'\u9fff' }
                val latinCount = recognizedText.count { it in 'A'..'Z' || it in 'a'..'z' }
                val ocrElapsed = SystemClock.elapsedRealtime() - ocrStartedAt
                val ocrDetails = "regiones=${result.regions.size}; bloques=${blocks.size}; kana=$kanaCount; kanji=$kanjiCount; latin=$latinCount; elapsed=${ocrElapsed}ms; ${result.diagnostics.orEmpty()}"
                DiagnosticLog.record(this@FloatingTranslatorService, "OCR_RESULT", if (blocks.isEmpty()) "OCR no produjo bloques utilizables." else "OCR detectó bloques de texto.", level = if (blocks.isEmpty()) "WARN" else "INFO", details = ocrDetails)
                recordDiagnostic(
                    "OCR: ${result.regions.size} regiones · ${blocks.size} bloques · " +
                        "${result.processingTimeMillis ?: -1} ms" +
                        (result.diagnostics?.let { " · $it" } ?: "")
                )
                val pending = withContext(Dispatchers.Main.immediate) {
                    acceptOcrBlocks(blocks)
                }
                if (pending == null && blocks.isNotEmpty()) {
                    DiagnosticLog.record(this@FloatingTranslatorService, "OCR_STABILITY", "Texto detectado; esperando estabilidad del fotograma.", details = "bloques=${blocks.size}; umbral=${STABLE_FRAMES}")
                }
                if (pending != null) {
                    DiagnosticLog.record(this@FloatingTranslatorService, "OCR_ACCEPTED", "Bloques OCR aceptados para traducción.", details = "bloques=${pending.second.size}")
                    val (generation, candidates) = pending
                    // OpenCV inpainting used to run inside acceptOcrBlocks on the main
                    // thread. Prepare all clean dialogue patches off-thread instead.
                    val restored = withContext(Dispatchers.Default) {
                        candidates.map { block ->
                            block.copy(
                                backgroundPatch = TextBackgroundRestorer.restore(frame.bitmap, block.roiBounds)
                            )
                        }
                    }
                    withContext(Dispatchers.Main.immediate) {
                        if (generation == overlayGeneration) {
                            pendingTranslation?.let(::releaseUnrenderedPatches)
                            pendingTranslation = restored
                            startPendingTranslation()
                        } else {
                            releaseUnrenderedPatches(restored)
                        }
                    }
                }
            } catch (error: Exception) {
                val detail = error.message ?: error.javaClass.simpleName
                DiagnosticLog.record(this@FloatingTranslatorService, "OCR_ERROR", "Falló el reconocimiento OCR.", level = "ERROR", details = error.javaClass.name + ": " + detail)
                recordDiagnostic("Error de OCR: $detail")
                withContext(Dispatchers.Main.immediate) {
                    controlBubble?.text = "!"
                    controlBubble?.contentDescription = "Error de OCR: $detail"
                }
            } finally {
                if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
                ocrBusy.set(false)
            }
        }
    }

    private fun extractScreenBlocks(
        result: OcrResult,
        frame: CaptureFrame,
        ignoreOverlayRects: Boolean,
    ): List<DetectedTextBlock> {
        val dialogueCandidates = result.regions.filter { region ->
            val kind = GameTextLayout.classify(region, result.imageWidth, result.imageHeight)
            region.text.trim().length >= MIN_BLOCK_LENGTH &&
                kind != GameTextKind.UI &&
                kind != GameTextKind.LOCATION &&
                kind != GameTextKind.SPEAKER
        }
        val assembled = DialogueBlockAssembler.assemble(
            dialogueCandidates,
            result.imageWidth,
            result.imageHeight,
        ).map { it.region }
        val screenRegions = ScreenCoordinateMapper.toScreen(
            regions = assembled,
            roiLeft = frame.roiLeft,
            roiTop = frame.roiTop,
            screenWidth = frame.screenWidth,
            screenHeight = frame.screenHeight,
        )
        // Snapshot is updated on the main thread; OCR reads immutable geometry off-thread.
        val overlayRects = if (ignoreOverlayRects) emptyList() else overlayBoundsSnapshot
        return screenRegions.mapNotNull { region ->
            val bounds = Rect(
                region.bounds.left, region.bounds.top, region.bounds.right, region.bounds.bottom
            )
            if (bounds.isEmpty || overlayRects.any { Rect.intersects(it, bounds) }) null
            else {
                // Include the antialiased outline and a narrow context ring.
                // Give inpainting enough context to cover antialiased Japanese glyph
                // edges, especially when PaddleOCR splits one phrase into fragments.
                val padding = (minOf(bounds.width(), bounds.height()) / 8).coerceIn(4, 10)
                bounds.inset(-padding, -padding)
                bounds.intersect(Rect(0, 0, frame.screenWidth, frame.screenHeight))
                val roiBounds = Rect(
                    (bounds.left - frame.roiLeft).coerceAtLeast(0),
                    (bounds.top - frame.roiTop).coerceAtLeast(0),
                    (bounds.right - frame.roiLeft).coerceAtMost(frame.bitmap.width),
                    (bounds.bottom - frame.roiTop).coerceAtMost(frame.bitmap.height),
                )
                DetectedTextBlock(
                    text = region.text,
                    bounds = bounds,
                    backgroundColor = sampleOverlayBackground(frame.bitmap, roiBounds),
                    roiBounds = roiBounds,
                )
            }
        }.sortedWith(compareBy<DetectedTextBlock> { it.bounds.top }.thenBy { it.bounds.left })
    }

    /** Estimates the dialogue panel color from a thin ring around the OCR box. */
    private fun sampleOverlayBackground(bitmap: Bitmap, bounds: Rect): Int {
        if (bounds.isEmpty || bitmap.isRecycled) return 0xE61B2432.toInt()
        val margin = (minOf(bounds.width(), bounds.height()) / 3).coerceAtLeast(3)
        val left = (bounds.left - margin).coerceIn(0, bitmap.width - 1)
        val right = (bounds.right + margin - 1).coerceIn(0, bitmap.width - 1)
        val top = (bounds.top - margin).coerceIn(0, bitmap.height - 1)
        val bottom = (bounds.bottom + margin - 1).coerceIn(0, bitmap.height - 1)
        val centerX = ((left + right) / 2).coerceIn(0, bitmap.width - 1)
        val centerY = ((top + bottom) / 2).coerceIn(0, bitmap.height - 1)
        val points = arrayOf(
            left to top, centerX to top, right to top,
            left to centerY, right to centerY,
            left to bottom, centerX to bottom, right to bottom,
        )
        var red = 0L
        var green = 0L
        var blue = 0L
        points.forEach { (x, y) ->
            val color = bitmap.getPixel(x, y)
            red += android.graphics.Color.red(color)
            green += android.graphics.Color.green(color)
            blue += android.graphics.Color.blue(color)
        }
        val count = points.size
        return android.graphics.Color.rgb(
            (red / count).toInt(),
            (green / count).toInt(),
            (blue / count).toInt(),
        )
    }

    private fun refreshOverlayBounds() {
        val bounds = mutableListOf<Rect>()
        controlBubble?.let { view ->
            val rect = Rect()
            if (view.getGlobalVisibleRect(rect) && !rect.isEmpty) bounds += rect
        }
        translatedViewBounds.values.forEach { bounds += Rect(it) }
        overlayBoundsSnapshot = bounds
        translatedOverlayVisible = translatedViewBounds.isNotEmpty()
    }

    private fun fingerprintOf(blocks: List<DetectedTextBlock>): String =
        blocks.joinToString("\n") { block ->
            val bounds = block.bounds
            val quantum = FINGERPRINT_COORDINATE_QUANTUM
            val normalizedText = block.text.trim().replace(Regex("\\s+"), " ")
            "$normalizedText|${bounds.left / quantum},${bounds.top / quantum}," +
                "${bounds.right / quantum},${bounds.bottom / quantum}"
        }

    private fun acceptOcrBlocks(
        blocks: List<DetectedTextBlock>,
    ): Pair<Int, List<DetectedTextBlock>>? {
        // An empty result while a translated block is visible usually means the
        // capture saw our own overlay and the OCR filter correctly rejected it.
        // Retire the old overlay only after a real frame change outside its bounds
        // (the frame gate masks those bounds), then force a clean OCR pass.
        if (blocks.isEmpty()) {
            if (translatedViews.isNotEmpty()) {
                overlayGeneration++
                pendingTranslation?.let(::releaseUnrenderedPatches)
                pendingTranslation = null
                clearTranslatedViews()
                lastTranslatedFingerprint = ""
                candidateFingerprint = ""
                candidateCount = 0
                candidateBlocks = emptyList()
                frameChangeGate.reset()
                recordDiagnostic("Diálogo anterior retirado; buscando el siguiente texto.")
            }
            return null
        }

        val fingerprint = fingerprintOf(blocks)
        if (fingerprint == candidateFingerprint) {
            candidateCount++
            candidateBlocks = blocks
        } else {
            candidateFingerprint = fingerprint
            candidateBlocks = blocks
            candidateCount = 1
        }

        if (candidateCount < STABLE_FRAMES || fingerprint == lastTranslatedFingerprint) {
            return null
        }

        // Invalidate older work now, but leave the currently visible translation
        // in place until the new translation and its clean patch are ready.
        overlayGeneration++
        pendingTranslation?.let(::releaseUnrenderedPatches)
        pendingTranslation = null
        val candidates = candidateBlocks.map { block ->
            DetectedTextBlock(
                text = block.text,
                bounds = Rect(block.bounds),
                backgroundColor = block.backgroundColor,
                roiBounds = Rect(block.roiBounds),
            )
        }
        return overlayGeneration to candidates
    }

    private fun startPendingTranslation() {
        if (!translationBusy.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (true) {
                    val blocks = pendingTranslation ?: break
                    pendingTranslation = null
                    val generation = overlayGeneration
                    val fingerprint = fingerprintOf(blocks)
                    if (fingerprint == lastTranslatedFingerprint) {
                        releaseUnrenderedPatches(blocks)
                        continue
                    }

                    val engine = ChaldeaRuntime.engine
                    val translationStartedAt = SystemClock.elapsedRealtime()
                    DiagnosticLog.record(this@FloatingTranslatorService, "TRANSLATION_START", "Iniciando traducción local.", details = "bloques=${blocks.size}; modelo=index-translate-2b.gguf; sourceMode=$sourceMode")
                    val model = java.io.File(filesDir, "models/index-translate-2b.gguf")
                    if (!engine.runtimeInfo().modelLoaded) {
                        check(model.isFile && model.length() > 0L) {
                            "No se encontró el GGUF. Importa el modelo en ChaldeaTranslator."
                        }
                        withContext(Dispatchers.IO) { engine.loadModel(model) }
                    }
                    val pipeline = cachedTranslationPipeline ?: run {
                        val glossary = withContext(Dispatchers.IO) {
                            GlossaryLoader.loadBundled(this@FloatingTranslatorService)
                        }
                        TranslationPipeline(engine, glossary).also {
                            cachedTranslationPipeline = it
                        }
                    }
                    // Translate the complete visible dialogue before touching the overlay.
                    // This prevents a frame containing a mixture of the previous and
                    // current Spanish lines while the local model works through a batch.
                    val readyToRender = mutableListOf<Triple<Int, DetectedTextBlock, String>>()
                    blocks.withIndex().toList().chunked(TRANSLATION_BATCH_SIZE).forEach { batch ->
                        if (generation != overlayGeneration) return@forEach
                        val uncached = batch.filter { (_, block) ->
                            translationCache.get(sourceMode.toString() + "|" + block.text) == null
                        }
                        val batchTranslations = if (uncached.size > 1) {
                            val markedSource = uncached.joinToString("\n") { (index, block) ->
                                "[[OCR_${index.toString().padStart(3, '0')}]] ${block.text}"
                            }
                            val context = "El texto contiene segmentos OCR. Cada línea comienza con una etiqueta ASCII [[OCR_NNN]]. " +
                                "Conserva cada etiqueta exactamente, en el mismo orden, y traduce solo el texto que sigue. " +
                                "Devuelve una línea marcada por segmento; no combines ni elimines segmentos."
                            val translatedBatch = withContext(Dispatchers.IO) {
                                pipeline.translate(
                                    TranslationInput(
                                        text = markedSource,
                                        context = context,
                                        maxTokens = minOf(1024, uncached.size * 160)
                                    )
                                ).translation
                            }
                            parseMarkedTranslations(translatedBatch)
                        } else {
                            emptyMap()
                        }

                        batch.forEach { (index, block) ->
                            if (generation != overlayGeneration) return@forEach
                            val cacheKey = sourceMode.toString() + "|" + block.text
                            val cached = translationCache.get(cacheKey)
                            val translated = cached ?: batchTranslations[index]?.takeIf { it.isNotBlank() }
                                ?: withContext(Dispatchers.IO) {
                                    pipeline.translate(TranslationInput(text = block.text, maxTokens = 256)).translation
                                }
                            if (cached == null && translated.isNotBlank()) translationCache.put(cacheKey, translated)
                            if (translated.isBlank()) DiagnosticLog.record(this@FloatingTranslatorService, "TRANSLATION_EMPTY", "El motor devolvió una traducción vacía.", level = "ERROR", details = "bloque=$index; caracteres_entrada=${block.text.length}")
                            if (generation == overlayGeneration && translated.isNotBlank()) {
                                readyToRender += Triple(index, block, translated)
                            }
                        }
                    }

                    DiagnosticLog.record(
                        this@FloatingTranslatorService,
                        "TRANSLATION_DONE",
                        "El motor terminó el lote de traducción.",
                        details = "bloques=${blocks.size}; salidas_no_vacias=${readyToRender.size}; caracteres_salida=" +
                            readyToRender.sumOf { it.third.length } + "; elapsed=${SystemClock.elapsedRealtime() - translationStartedAt}ms"
                    )
                    if (generation == overlayGeneration) {
                        // Commit all translated lines to the transparent layer together.
                        val renderable = readyToRender.filter { it.second.backgroundPatch != null }
                        readyToRender.forEach { (index, block, translated) ->
                            block.backgroundPatch?.let { patch ->
                                showTranslatedBlock(index, block.bounds, translated, block.backgroundColor, patch)
                            }
                        }
                        lastTranslatedFingerprint = fingerprint
                        removeStaleTranslatedViews(blocks.indices.toSet())
                        DiagnosticLog.record(
                            this@FloatingTranslatorService,
                            "OVERLAY_RENDER",
                            "El overlay terminó de procesar las traducciones.",
                            details = "salidas=${readyToRender.size}; con_parche=${renderable.size}; bloques=${blocks.size}"
                        )
                    }
                    releaseUnrenderedPatches(blocks)
                }
            } catch (error: Exception) {
                val detail = error.message ?: error.javaClass.simpleName
                DiagnosticLog.record(this@FloatingTranslatorService, "TRANSLATION_ERROR", "Falló la traducción local.", level = "ERROR", details = error.javaClass.name + ": " + detail)
                recordDiagnostic("Error de traducción OCR: $detail")
                controlBubble?.text = "!"
                controlBubble?.contentDescription = "Error de traducción: $detail"
            } finally {
                translationBusy.set(false)
                if (pendingTranslation != null) startPendingTranslation()
            }
        }
    }

    private fun parseMarkedTranslations(output: String): Map<Int, String> {
        val marker = Regex("""^\s*\[\[OCR_(\d{3})]]\s*(.*)$""")
        val parsed = linkedMapOf<Int, String>()
        var currentId: Int? = null
        val currentText = StringBuilder()

        fun flush() {
            val id = currentId ?: return
            val value = currentText.toString().trim()
            if (value.isNotBlank()) parsed[id] = value
            currentId = null
            currentText.setLength(0)
        }

        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim().removePrefix("```").removeSuffix("```").trim()
            val match = marker.matchEntire(line)
            if (match != null) {
                flush()
                currentId = match.groupValues[1].toIntOrNull()
                currentText.append(match.groupValues[2])
            } else if (currentId != null && line.isNotBlank()) {
                if (currentText.isNotEmpty()) currentText.append(' ')
                currentText.append(line)
            }
        }
        flush()
        return parsed
    }

    private fun releaseUnrenderedPatches(blocks: List<DetectedTextBlock>) {
        blocks.forEach { block ->
            val patch = block.backgroundPatch ?: return@forEach
            if (translatedBackgrounds.values.none { it === patch } && !patch.isRecycled) {
                patch.recycle()
            }
        }
    }

    private fun showTranslatedBlock(
        index: Int,
        sourceBounds: Rect,
        translated: String,
        backgroundColor: Int,
        backgroundPatch: Bitmap,
    ) {
        val layer = translationLayer ?: return
        val view = translatedViews.getOrPut(index) {
            TextView(this).apply {
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 12f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                textAlignment = android.view.View.TEXT_ALIGNMENT_VIEW_START
                textDirection = android.view.View.TEXT_DIRECTION_FIRST_STRONG
                setPadding(dp(4), 0, dp(4), 0)
                maxLines = MAX_TRANSLATED_LINES
                includeFontPadding = false
                setHorizontallyScrolling(false)
                setLineSpacing(dp(1).toFloat(), 1.0f)
                letterSpacing = 0.005f
                // FGO dialogue glyphs have a dark edge/shadow; reproduce that
                // contrast so Spanish does not look like a flat subtitle sticker.
                setShadowLayer(dp(1).toFloat(), 0f, dp(1).toFloat(), 0xD9000000.toInt())
                if (Build.VERSION.SDK_INT >= 26) {
                    setAutoSizeTextTypeUniformWithConfiguration(
                        7, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP
                    )
                }
            }.also { layer.addView(it) }
        }

        view.text = translated
        val left = sourceBounds.left.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
        val top = sourceBounds.top.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
        val width = sourceBounds.width().coerceIn(1, (screenWidth - left).coerceAtLeast(1))
        val height = sourceBounds.height().coerceIn(1, (screenHeight - top).coerceAtLeast(1))
        val luminance = 0.2126 * android.graphics.Color.red(backgroundColor) +
            0.7152 * android.graphics.Color.green(backgroundColor) +
            0.0722 * android.graphics.Color.blue(backgroundColor)
        view.setTextColor(if (luminance < 145) 0xFFFFFFFF.toInt() else 0xFF171717.toInt())
        val previousPatch = translatedBackgrounds[index]
        // Draw the locally reconstructed game pixels beneath the Spanish text.
        // This keeps panel gradients, borders and nearby artwork instead of
        // replacing the whole OCR box with a flat sampled color.
        view.background = BitmapDrawable(resources, backgroundPatch).apply {
            setFilterBitmap(false)
        }
        translatedBackgrounds[index] = backgroundPatch
        if (previousPatch !== backgroundPatch && previousPatch?.isRecycled == false) {
            previousPatch.recycle()
        }
        val params = FrameLayout.LayoutParams(width, height).apply {
            leftMargin = left
            topMargin = top
        }
        view.layoutParams = params
        translatedViewBounds[index] = Rect(left, top, left + width, top + height)
        refreshOverlayBounds()
    }

    private fun removeStaleTranslatedViews(validIndices: Set<Int>) {
        val staleIndices = translatedViews.keys.filterNot(validIndices::contains)
        staleIndices.forEach { index ->
            translatedViews.remove(index)?.let { view -> translationLayer?.removeView(view) }
            translatedViewBounds.remove(index)
            translatedBackgrounds.remove(index)?.let { if (!it.isRecycled) it.recycle() }
        }
        refreshOverlayBounds()
    }

    private fun clearTranslatedViews() {
        translatedViews.values.forEach { translationLayer?.removeView(it) }
        translatedViews.clear()
        translatedViewBounds.clear()
        translatedBackgrounds.values.forEach { if (!it.isRecycled) it.recycle() }
        translatedBackgrounds.clear()
        refreshOverlayBounds()
    }

    private fun showOverlay() {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        val layer = FrameLayout(this)
        translationLayer = layer
        val translationParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(layer, translationParams)

        val bubble = TextView(this).apply {
            text = "CC"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE62A5365.toInt())
                setStroke(dp(1), 0xFF78D8C8.toInt())
            }
            setOnClickListener {
                val enabled = !captureEnabled.get()
                captureEnabled.set(enabled)
                if (enabled) frameChangeGate.reset()
                text = if (enabled) "CC" else "Ⅱ"
                recordDiagnostic(if (enabled) "Captura reanudada." else "Captura pausada.")
            }
            setOnLongClickListener {
                stopSelf()
                true
            }
            contentDescription = "Tocar para pausar o reanudar; mantener pulsado para cerrar ChaldeaTranslator"
        }
        controlBubble = bubble
        val bubbleParams = WindowManager.LayoutParams(
            dp(BUBBLE_SIZE_DP),
            dp(BUBBLE_SIZE_DP),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(110)
        }
        windowManager.addView(bubble, bubbleParams)
        refreshOverlayBounds()
    }

    private fun ensureModelReady() {
        scope.launch {
            try {
                paddleEngine?.close()
                paddleEngine = PaddleOcrModelManager.createEngine(this@FloatingTranslatorService)

                val engine = ChaldeaRuntime.engine
                if (!engine.runtimeInfo().modelLoaded) {
                    val model = java.io.File(filesDir, "models/index-translate-2b.gguf")
                    check(model.isFile && model.length() > 0L) {
                        "Importa primero el GGUF en ChaldeaTranslator."
                    }
                    withContext(Dispatchers.IO) { engine.loadModel(model) }
                }
                captureEnabled.set(true)
                controlBubble?.text = "CC"
                DiagnosticLog.record(this@FloatingTranslatorService, "READY", "OCR y motor local inicializados.", details = "modelo_cargado=${engine.runtimeInfo().modelLoaded}; captura=activa")
                recordDiagnostic("OCR y motor local listos. Captura activa.")
            } catch (error: Exception) {
                val detail = error.message ?: error.javaClass.simpleName
                DiagnosticLog.record(this@FloatingTranslatorService, "MODEL_INIT_ERROR", "No se pudieron preparar los modelos.", level = "ERROR", details = error.javaClass.name + ": " + detail)
                recordDiagnostic("Error al preparar modelos: $detail")
                controlBubble?.text = "!"
                controlBubble?.contentDescription = detail
            }
        }
    }

    private fun recordDiagnostic(message: String) {
        val stage = when {
            message.startsWith("Error de OCR") -> "OCR_ERROR"
            message.startsWith("Error de traducción") -> "TRANSLATION_ERROR"
            message.startsWith("No se pudo iniciar") -> "CAPTURE_ERROR"
            else -> "STATUS"
        }
        if (!message.startsWith("OCR:")) {
            DiagnosticLog.record(this, stage, message, level = if (stage.endsWith("ERROR")) "ERROR" else "INFO")
        }
        getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
            .putString(DIAGNOSTICS_LAST_STATUS, message)
            .putLong(DIAGNOSTICS_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        captureEnabled.set(false)
        ocrBusy.set(false)
        clearTranslatedViews()
        try {
            translationLayer?.let { windowManager.removeView(it) }
        } catch (_: Exception) {
        }
        try {
            controlBubble?.let { windowManager.removeView(it) }
        } catch (_: Exception) {
        }
        translationLayer = null
        controlBubble = null
        try { projection?.unregisterCallback(projectionCallback) } catch (_: Exception) {}
        try { imageReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        projection?.stop()
        projection = null
        frameChangeGate.reset()
        // Cancel service work first, then release ONNX sessions off the main thread.
        scope.cancel()
        val engineToClose = paddleEngine
        paddleEngine = null
        if (engineToClose != null) {
            worker.post { runCatching { engineToClose.close() } }
        }
        workerThread.quitSafely()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Traductor superpuesto",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_STOP = "com.sebinis2011.chaldeatranslator.STOP_FLOATING_TRANSLATOR"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val CHANNEL_ID = "chaldea_floating_translator"
        private const val NOTIFICATION_ID = 7312
        private const val FRAME_INTERVAL_MS = 250L
        private const val CLEAN_CAPTURE_SETTLE_MS = 40L
        private const val CLEAN_CAPTURE_TIMEOUT_MS = 600L
        private const val ROI_TOP_RATIO = 0.42f
        private const val SAMPLE_COLUMNS = 32
        private const val SAMPLE_ROWS = 24
        private const val STABLE_FRAMES = 2
        private const val FINGERPRINT_COORDINATE_QUANTUM = 8
        private const val SOURCE_AUTO = 0
        private const val SOURCE_NA = 1
        private const val SOURCE_JP = 2
        private const val MIN_BLOCK_LENGTH = 1
        private const val MAX_BLOCKS_PER_FRAME = 64
        private const val TRANSLATION_BATCH_SIZE = 6
        private const val MAX_TRANSLATED_LINES = 5
        private const val BUBBLE_SIZE_DP = 42
        const val DIAGNOSTICS_PREFS = "chaldea_diagnostics"
        const val DIAGNOSTICS_LAST_STATUS = "last_status"
        const val DIAGNOSTICS_UPDATED_AT = "updated_at"
    }
}
