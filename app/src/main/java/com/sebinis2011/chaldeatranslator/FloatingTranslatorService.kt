package com.sebinis2011.chaldeatranslator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.util.LruCache
import android.util.Log
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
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
import dev.chaldea.ocr.paddle.PaddleOcrEngine
import com.sebinis2011.chaldeatranslator.translation.GlossaryLoader
import com.sebinis2011.chaldeatranslator.translation.TranslationInput
import com.sebinis2011.chaldeatranslator.translation.TranslationPipeline
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DetectedTextBlock(val text: String, val bounds: Rect)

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
    @Volatile private var paddleEngine: PaddleOcrEngine? = null

    private lateinit var windowManager: WindowManager
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var translationLayer: FrameLayout? = null
    private var controlBubble: TextView? = null
    private val translatedViews = mutableMapOf<Int, TextView>()
    private var screenWidth = 0
    private var screenHeight = 0
    private var lastFrameAt = 0L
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
        } catch (_: Exception) {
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
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 3).also { reader ->
            reader.setOnImageAvailableListener({ source ->
                var image: Image? = null
                try {
                    image = source.acquireLatestImage()
                    if (image != null && captureEnabled.get() && !translationBusy.get()) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastFrameAt >= FRAME_INTERVAL_MS && ocrBusy.compareAndSet(false, true)) {
                            var frameBitmap: Bitmap? = null
                            try {
                                val decoded = imageToBitmap(image)
                                frameBitmap = decoded
                                lastFrameAt = now
                                runOcr(decoded)
                                // Ownership moves to runOcr and its inference coroutine.
                                frameBitmap = null
                            } catch (error: Exception) {
                                frameBitmap?.recycle()
                                ocrBusy.set(false)
                                throw error
                            }
                        }
                    }
                } catch (_: Exception) {
                    // A dropped frame must not stop continuous capture.
                } finally {
                    image?.close()
                }
            }, worker)
        }
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, worker)
        virtualDisplay = projection?.createVirtualDisplay(
            "ChaldeaContinuousTranslator",
            screenWidth,
            screenHeight,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            worker
        )
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val paddedWidth = image.width +
            (plane.rowStride - plane.pixelStride * image.width) / plane.pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        padded.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun runOcr(bitmap: Bitmap) {
        val ocrStartedAt = SystemClock.elapsedRealtime()
        val engine = paddleEngine
        if (engine == null) {
            bitmap.recycle()
            ocrBusy.set(false)
            return
        }
        // PaddleOCR is synchronous: keep the capture callback free and retain the
        // bitmap until ONNX Runtime has completed recognition.
        scope.launch(Dispatchers.Default) {
            try {
                val result = engine.recognize(OcrInput(bitmap), OcrOptions(maxRegions = MAX_BLOCKS_PER_FRAME))
                val blocks = extractScreenBlocks(result)
                Log.d(TAG, "OCR ${SystemClock.elapsedRealtime() - ocrStartedAt}ms; regiones=${result.regions.size}; bloques=${blocks.size}")
                withContext(Dispatchers.Main.immediate) {
                    if (blocks.isNotEmpty()) acceptOcrBlocks(blocks)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main.immediate) { controlBubble?.text = "!" }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
                ocrBusy.set(false)
            }
        }
    }

    private fun extractScreenBlocks(result: OcrResult): List<DetectedTextBlock> {
        val bubbleRect = Rect()
        controlBubble?.getGlobalVisibleRect(bubbleRect)
        return result.regions.mapNotNull { region ->
            val value = region.text.trim()
            if (value.length < MIN_BLOCK_LENGTH) return@mapNotNull null
            val source = region.bounds
            val bounds = Rect(
                source.left.coerceIn(0, (screenWidth - 1).coerceAtLeast(0)),
                source.top.coerceIn(0, (screenHeight - 1).coerceAtLeast(0)),
                source.right.coerceIn(1, screenWidth.coerceAtLeast(1)),
                source.bottom.coerceIn(1, screenHeight.coerceAtLeast(1))
            )
            if (bounds.isEmpty || bubbleRect.contains(bounds.centerX(), bounds.centerY())) return@mapNotNull null
            DetectedTextBlock(value, bounds)
        }.sortedWith(compareBy<DetectedTextBlock> { it.bounds.top }.thenBy { it.bounds.left })
    }

    private fun acceptOcrBlocks(blocks: List<DetectedTextBlock>) {
        val fingerprint = blocks.joinToString("\n") { it.text }
        if (fingerprint == candidateFingerprint) {
            candidateCount++
            candidateBlocks = blocks
        } else {
            candidateFingerprint = fingerprint
            candidateBlocks = blocks
            candidateCount = 1
        }

        if (candidateCount >= STABLE_FRAMES && fingerprint != lastTranslatedFingerprint) {
            overlayGeneration++
            clearTranslatedViews()
            pendingTranslation = candidateBlocks.map { DetectedTextBlock(it.text, Rect(it.bounds)) }
            startPendingTranslation()
        }
    }

    private fun startPendingTranslation() {
        if (!translationBusy.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (true) {
                    val blocks = pendingTranslation ?: break
                    pendingTranslation = null
                    val generation = overlayGeneration
                    val fingerprint = blocks.joinToString("\n") { it.text }
                    if (fingerprint == lastTranslatedFingerprint) continue

                    val engine = ChaldeaRuntime.engine
                    val model = java.io.File(filesDir, "models/index-translate-2b.gguf")
                    if (!engine.runtimeInfo().modelLoaded) {
                        check(model.isFile && model.length() > 0L) {
                            "No se encontró el GGUF. Importa el modelo en ChaldeaTranslator."
                        }
                        withContext(Dispatchers.IO) { engine.loadModel(model) }
                    }
                    val glossary = withContext(Dispatchers.IO) {
                        GlossaryLoader.loadBundled(this@FloatingTranslatorService)
                    }

                    val pipeline = TranslationPipeline(engine, glossary)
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
                            val batchStartedAt = SystemClock.elapsedRealtime()
                            // Estimate output from source length instead of granting every
                            // short OCR block 160 tokens by default.
                            val outputBudget = minOf(
                                768,
                                maxOf(96, uncached.sumOf { (_, block) -> block.text.length } * 2 + uncached.size * 24)
                            )
                            val translatedBatch = withContext(Dispatchers.IO) {
                                pipeline.translate(
                                    TranslationInput(
                                        text = markedSource,
                                        context = context,
                                        maxTokens = outputBudget
                                    )
                                ).translation
                            }
                            val parsed = parseMarkedTranslations(translatedBatch)
                            Log.d(
                                TAG,
                                "Lote OCR: bloques=${uncached.size}; asignados=${parsed.size}; presupuesto=$outputBudget; " +
                                    "tiempo=${SystemClock.elapsedRealtime() - batchStartedAt}ms"
                            )
                            parsed
                        } else {
                            emptyMap()
                        }

                        batch.forEach { (index, block) ->
                            if (generation != overlayGeneration) return@forEach
                            val cacheKey = sourceMode.toString() + "|" + block.text
                            val cached = translationCache.get(cacheKey)
                            val batchValue = batchTranslations[index]?.takeIf { it.isNotBlank() }
                            val fallbackStartedAt = SystemClock.elapsedRealtime()
                            val translated = cached ?: batchValue ?: withContext(Dispatchers.IO) {
                                pipeline.translate(
                                    TranslationInput(
                                        text = block.text,
                                        maxTokens = minOf(256, maxOf(64, block.text.length * 2 + 32))
                                    )
                                ).translation
                            }
                            if (cached == null && batchValue == null) {
                                Log.d(TAG, "Fallback OCR #$index: ${SystemClock.elapsedRealtime() - fallbackStartedAt}ms; chars=${block.text.length}")
                            }
                            if (cached == null && translated.isNotBlank()) translationCache.put(cacheKey, translated)
                            if (generation == overlayGeneration && translated.isNotBlank()) {
                                showTranslatedBlock(index, block.bounds, translated)
                            }
                        }
                    }

                    if (generation == overlayGeneration) {
                        lastTranslatedFingerprint = fingerprint
                    }
                }
            } catch (_: Exception) {
                controlBubble?.text = "!"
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

    private fun showTranslatedBlock(index: Int, sourceBounds: Rect, translated: String) {
        val layer = translationLayer ?: return
        val view = translatedViews.getOrPut(index) {
            TextView(this).apply {
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 13f
                setPadding(dp(7), dp(4), dp(7), dp(4))
                maxLines = MAX_TRANSLATED_LINES
                includeFontPadding = false
                background = GradientDrawable().apply {
                    setColor(0xE61B2432.toInt())
                    cornerRadius = dp(7).toFloat()
                }
            }.also { layer.addView(it) }
        }

        view.text = translated
        val left = sourceBounds.left.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
        val top = sourceBounds.top.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
        val maxWidth = minOf(dp(340), (screenWidth - left).coerceAtLeast(1))
        val minWidth = minOf(dp(150), maxWidth)
        val width = (sourceBounds.width() + dp(72)).coerceIn(minWidth, maxWidth)
        val maxHeight = minOf(dp(150), (screenHeight - top).coerceAtLeast(1))
        val minHeight = minOf(dp(42), maxHeight)
        val height = (sourceBounds.height() + dp(24)).coerceIn(minHeight, maxHeight)
        val params = FrameLayout.LayoutParams(width, height).apply {
            leftMargin = left
            topMargin = top
        }
        view.layoutParams = params
    }

    private fun clearTranslatedViews() {
        translatedViews.values.forEach { translationLayer?.removeView(it) }
        translatedViews.clear()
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
                text = if (enabled) "CC" else "Ⅱ"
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
            } catch (_: Exception) {
                controlBubble?.text = "!"
            }
        }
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
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        projection?.stop()
        projection = null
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
        private const val TAG = "ChaldeaLatency"
        private const val CHANNEL_ID = "chaldea_floating_translator"
        private const val NOTIFICATION_ID = 7312
        private const val FRAME_INTERVAL_MS = 950L
        private const val STABLE_FRAMES = 2
        private const val SOURCE_AUTO = 0
        private const val SOURCE_NA = 1
        private const val SOURCE_JP = 2
        private const val MIN_BLOCK_LENGTH = 2
        private const val MAX_BLOCKS_PER_FRAME = 64
        private const val TRANSLATION_BATCH_SIZE = 6
        private const val MAX_TRANSLATED_LINES = 5
        private const val BUBBLE_SIZE_DP = 42
    }
}
