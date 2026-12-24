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
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.mlkit.MlKitLatinOcrEngine
import dev.chaldea.ocr.paddle.PaddleOcrEngine
import com.sebinis2011.chaldeatranslator.screen.IntBox
import com.sebinis2011.chaldeatranslator.screen.LanguageHeuristics
import com.sebinis2011.chaldeatranslator.screen.OverlayLayoutSolver
import com.sebinis2011.chaldeatranslator.screen.ReadingOrderSorter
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

private data class DetectedTextBlock(
    val text: String,
    val bounds: Rect,
    val languageTag: String? = null,
)

private fun Rect.toIntBox(): IntBox = IntBox(left, top, right, bottom)

/**
 * Continuous on-device FGO translator.
 *
 * Each OCR block is translated independently and rendered over its source
 * coordinates. A small touchable bubble is kept separate from the
 * non-touchable translation layer so the game remains fully interactive.
 *
 * Capture integrity (issue #13, findings 1 and 2):
 * - the translation layer and the bubble are hidden for a short settle window
 *   before every screen read, so the OCR never sees its own translation
 *   patches and the original game text under them becomes visible again;
 * - the capture loop runs on a fixed cadence and always reads the latest
 *   frame, so a screen change during OCR or inference is re-evaluated on the
 *   next tick instead of being silently discarded;
 * - bounds of app-owned views are additionally filtered as a fallback in
 *   case a frame was still composed with the overlay visible.
 *
 * Terminology: the curated glossary plus the Atlas Academy name database
 * (spoiler-free, names only) are loaded once and shared by every cycle;
 * canonical FGO names found in the OCR text are preserved verbatim in the
 * Spanish translation.
 */
class FloatingTranslatorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ocrBusy = AtomicBoolean(false)
    private val translationBusy = AtomicBoolean(false)
    private val translationCache = object : LruCache<String, String>(128) {}
    private val captureEnabled = AtomicBoolean(false)
    @Volatile private var paddleEngine: PaddleOcrEngine? = null
    @Volatile private var mlKitEngine: MlKitLatinOcrEngine? = null

    private lateinit var windowManager: WindowManager
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private val mainHandler = Handler(Looper.getMainLooper())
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
    @Volatile private var appOwnedRegions: List<IntBox> = emptyList()
    private val pipelineLock = Any()
    @Volatile private var cachedPipeline: TranslationPipeline? = null
    private val captureTick = Runnable { runCaptureTick() }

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
            // Frames are pulled on a fixed cadence by runCaptureTick; the
            // listener only keeps the surface alive. OCR must never run from a
            // push callback because the newest frame may still contain our
            // own overlay.
            reader.setOnImageAvailableListener({ _ -> Unit }, worker)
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
        // Pull loop instead of push: latest-frame wins, frames are never queued.
        worker.postDelayed(captureTick, FIRST_FRAME_DELAY_MS)
    }

    private fun runCaptureTick() {
        val canCapture = captureEnabled.get() &&
            projection != null &&
            imageReader != null &&
            !translationBusy.get() &&
            ocrBusy.compareAndSet(false, true)
        if (canCapture) {
            hideOverlayForCapture {
                var frameBitmap: Bitmap? = null
                try {
                    val image = imageReader?.acquireLatestImage()
                    if (image != null) {
                        image.use { frameBitmap = imageToBitmap(it) }
                        if (frameBitmap != null) lastFrameAt = SystemClock.elapsedRealtime()
                    }
                } catch (_: Exception) {
                    // A dropped frame must not stop the capture loop.
                    frameBitmap?.recycle()
                    frameBitmap = null
                }
                restoreOverlayAfterCapture {
                    val bitmap = frameBitmap
                    if (bitmap != null) runOcr(bitmap) else ocrBusy.set(false)
                }
            }
        }
        worker.postDelayed(captureTick, FRAME_INTERVAL_MS)
    }

    private fun hideOverlayForCapture(onHidden: Runnable) {
        mainHandler.post {
            try {
                translationLayer?.visibility = View.INVISIBLE
                controlBubble?.visibility = View.INVISIBLE
            } finally {
                // Give the compositor a short window to compose a frame without
                // our overlay. 120 ms covers slow devices while keeping the
                // blink imperceptible between capture cycles.
                worker.postDelayed(onHidden, CAPTURE_SETTLE_MS)
            }
        }
    }

    private fun restoreOverlayAfterCapture(onRestored: Runnable) {
        mainHandler.post {
            try {
                translationLayer?.visibility = View.VISIBLE
                controlBubble?.visibility = View.VISIBLE
            } finally {
                worker.post(onRestored)
            }
        }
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

    /**
     * Hybrid OCR router: ML Kit Latin is the best on-device reader for English
     * UI text; the bundled PP-OCRv6 model covers Japanese (horizontal and
     * rotated vertical) and everything in AUTO mode.
     */
    private fun engineFor(mode: Int): Pair<OcrEngine?, List<String>> {
        val paddle = paddleEngine
        val latin = mlKitEngine
        return when (mode) {
            SOURCE_NA -> when {
                latin != null -> latin to listOf(LANGUAGE_HINT_EN)
                paddle != null -> paddle to listOf(LANGUAGE_HINT_EN)
                else -> null to emptyList()
            }
            SOURCE_JP -> paddle?.let { it to listOf(LANGUAGE_HINT_JA) } ?: (null to emptyList())
            else -> paddle?.let { it to emptyList<String>() } ?: (null to emptyList())
        }
    }

    private fun runOcr(bitmap: Bitmap) {
        val (engine, languageTags) = engineFor(sourceMode)
        if (engine == null) {
            bitmap.recycle()
            ocrBusy.set(false)
            return
        }
        // Recognition is synchronous: keep the capture thread free and retain
        // the bitmap until the engine has completed recognition.
        scope.launch(Dispatchers.Default) {
            try {
                val result = engine.recognize(
                    OcrInput(bitmap),
                    OcrOptions(
                        languageTags = languageTags,
                        maxRegions = MAX_BLOCKS_PER_FRAME,
                    ),
                )
                val blocks = extractScreenBlocks(result)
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
        val appOwned = appOwnedRegions
        val blocks = result.regions.mapNotNull { region ->
            val value = region.text.trim()
            if (value.length < MIN_BLOCK_LENGTH) return@mapNotNull null
            val source = region.bounds
            val bounds = Rect(
                source.left.coerceIn(0, (screenWidth - 1).coerceAtLeast(0)),
                source.top.coerceIn(0, (screenHeight - 1).coerceAtLeast(0)),
                source.right.coerceIn(1, screenWidth.coerceAtLeast(1)),
                source.bottom.coerceIn(1, screenHeight.coerceAtLeast(1))
            )
            if (bounds.width() <= 0 || bounds.height() <= 0) return@mapNotNull null
            // Residual self-capture guard: drop blocks whose center falls inside
            // one of our own windows even when the frame was captured clean.
            val box = bounds.toIntBox()
            if (appOwned.any { it.containsPoint(box.centerX, box.centerY) }) return@mapNotNull null
            DetectedTextBlock(
                text = value,
                bounds = bounds,
                languageTag = region.languageTag ?: LanguageHeuristics.dominantScript(value),
            )
        }
        return ReadingOrderSorter.sort(blocks) { it.bounds.toIntBox() }
    }

    private fun fingerprintOf(blocks: List<DetectedTextBlock>): String =
        screenBlocksFingerprint(
            blocks.map { block ->
                FingerprintBlock(
                    text = block.text,
                    left = block.bounds.left,
                    top = block.bounds.top,
                    right = block.bounds.right,
                    bottom = block.bounds.bottom,
                )
            },
            screenWidth,
            screenHeight,
        )

    private fun acceptOcrBlocks(blocks: List<DetectedTextBlock>) {
        val fingerprint = fingerprintOf(blocks)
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
            pendingTranslation = candidateBlocks.map { DetectedTextBlock(it.text, Rect(it.bounds), it.languageTag) }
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
                    val fingerprint = fingerprintOf(blocks)
                    if (fingerprint == lastTranslatedFingerprint) continue

                    val engine = ChaldeaRuntime.engine
                    val model = java.io.File(filesDir, "models/index-translate-2b.gguf")
                    if (!engine.runtimeInfo().modelLoaded) {
                        check(model.isFile && model.length() > 0L) {
                            "No se encontró el GGUF. Importa el modelo en ChaldeaTranslator."
                        }
                        withContext(Dispatchers.IO) { engine.loadModel(model) }
                    }
                    val pipeline = withContext(Dispatchers.IO) { obtainTranslationPipeline() }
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

    /**
     * Builds the translation pipeline once: the glossary and the Atlas name
     * index (thousands of entries) are parsed a single time and reused by
     * every capture cycle instead of being reloaded per frame batch.
     */
    private fun obtainTranslationPipeline(): TranslationPipeline {
        cachedPipeline?.let { return it }
        synchronized(pipelineLock) {
            cachedPipeline?.let { return it }
            val glossary = GlossaryLoader.loadBundled(this)
            val atlasNames = GlossaryLoader.loadAtlasNames(this)
            val pipeline = TranslationPipeline(ChaldeaRuntime.engine, glossary, atlasNames)
            cachedPipeline = pipeline
            return pipeline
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
                gravity = Gravity.TOP or Gravity.START
                includeFontPadding = false
                ellipsize = TextUtils.TruncateAt.END
                maxLines = MAX_TRANSLATED_LINES
                // Autosize keeps longer Spanish text readable inside the patch:
                // 9 sp floor guarantees legibility, 14 sp ceiling keeps the patch
                // compact (previously fixed 13 sp with hard truncation).
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    this,
                    AUTOSIZE_MIN_SP,
                    AUTOSIZE_MAX_SP,
                    AUTOSIZE_STEP_SP,
                    TypedValue.COMPLEX_UNIT_SP,
                )
                setPadding(dp(7), dp(4), dp(7), dp(4))
                background = GradientDrawable().apply {
                    setColor(0xE61B2432.toInt())
                    cornerRadius = dp(7).toFloat()
                }
            }.also { layer.addView(it) }
        }

        view.text = translated
        val layout = OverlayLayoutSolver.compute(
            source = sourceBounds.toIntBox(),
            textLength = translated.length,
            params = OverlayLayoutSolver.Parameters(
                screenW = screenWidth,
                screenH = screenHeight,
                densityScale = resources.displayMetrics.density.toDouble(),
            ),
        )
        view.layoutParams = FrameLayout.LayoutParams(layout.width, layout.height).apply {
            leftMargin = layout.left
            topMargin = layout.top
        }
        refreshAppOwnedRegionsSnapshot()
    }

    /** Main-thread snapshot of our own windows used by the OCR self-capture guard. */
    private fun refreshAppOwnedRegionsSnapshot() {
        val regions = mutableListOf<IntBox>()
        controlBubble?.let { bubble ->
            if (bubble.visibility == View.VISIBLE) {
                val rect = Rect()
                bubble.getGlobalVisibleRect(rect)
                if (!rect.isEmpty) regions += rect.toIntBox()
            }
        }
        translatedViews.values.forEach { view ->
            if (view.visibility == View.VISIBLE) {
                val rect = Rect()
                view.getGlobalVisibleRect(rect)
                if (!rect.isEmpty) regions += rect.toIntBox()
            }
        }
        appOwnedRegions = regions
    }

    private fun clearTranslatedViews() {
        translatedViews.values.forEach { translationLayer?.removeView(it) }
        translatedViews.clear()
        refreshAppOwnedRegionsSnapshot()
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
        refreshAppOwnedRegionsSnapshot()
    }

    private fun ensureModelReady() {
        scope.launch {
            controlBubble?.text = "…"
            try {
                paddleEngine?.close()
                paddleEngine = PaddleOcrModelManager.createEngine(this@FloatingTranslatorService)
                try {
                    mlKitEngine?.close()
                    mlKitEngine = MlKitLatinOcrEngine()
                } catch (_: Exception) {
                    // English falls back to the Paddle engine when ML Kit is unavailable.
                    mlKitEngine = null
                }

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
        worker.removeCallbacks(captureTick)
        mainHandler.removeCallbacksAndMessages(null)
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
        // Cancel service work first, then release engine sessions off the main thread.
        scope.cancel()
        val engineToClose = paddleEngine
        val latinToClose = mlKitEngine
        paddleEngine = null
        mlKitEngine = null
        if (engineToClose != null || latinToClose != null) {
            worker.post {
                runCatching { engineToClose?.close() }
                runCatching { latinToClose?.close() }
            }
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
        private const val FRAME_INTERVAL_MS = 950L
        private const val FIRST_FRAME_DELAY_MS = 600L
        private const val CAPTURE_SETTLE_MS = 120L
        private const val LANGUAGE_HINT_EN = "en"
        private const val LANGUAGE_HINT_JA = "ja"
        private const val AUTOSIZE_MIN_SP = 9
        private const val AUTOSIZE_MAX_SP = 14
        private const val AUTOSIZE_STEP_SP = 1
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
