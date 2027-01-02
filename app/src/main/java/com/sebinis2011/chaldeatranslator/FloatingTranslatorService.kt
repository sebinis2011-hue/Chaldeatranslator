package com.sebinis2011.chaldeatranslator

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.util.LruCache
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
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
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult
import com.sebinis2011.chaldeatranslator.overlay.GhostCompensation
import com.sebinis2011.chaldeatranslator.overlay.PatchBackgroundDrawable
import com.sebinis2011.chaldeatranslator.screen.IntBox
import com.sebinis2011.chaldeatranslator.screen.LanguageHeuristics
import com.sebinis2011.chaldeatranslator.screen.OverlayPresence
import com.sebinis2011.chaldeatranslator.screen.OverlayBlockIdentity
import com.sebinis2011.chaldeatranslator.screen.OverlayBlockKey
import com.sebinis2011.chaldeatranslator.screen.ReadPacer
import com.sebinis2011.chaldeatranslator.screen.StableSubset
import com.sebinis2011.chaldeatranslator.screen.ReadingOrderSorter
import com.sebinis2011.chaldeatranslator.screen.ReadingStabilizer
import com.sebinis2011.chaldeatranslator.capture.FrameChangeGate
import com.sebinis2011.chaldeatranslator.ocr.DialogueBlockAssembler
import com.sebinis2011.chaldeatranslator.ocr.GameTextKind
import com.sebinis2011.chaldeatranslator.ocr.GameTextLayout
import com.sebinis2011.chaldeatranslator.ocr.ScreenCoordinateMapper
import com.sebinis2011.chaldeatranslator.ocr.TextBackgroundRestorer
import com.sebinis2011.chaldeatranslator.screen.VerticalTextLayout
import dev.chaldea.ocr.fusion.FusionOcrEngine
import com.sebinis2011.chaldeatranslator.translation.UserGlossary
import com.sebinis2011.chaldeatranslator.translation.TermCandidateExtractor
import com.sebinis2011.chaldeatranslator.translation.GlossaryLoader
import com.sebinis2011.chaldeatranslator.translation.ModelSelection
import com.sebinis2011.chaldeatranslator.translation.ModelCatalog
import com.sebinis2011.chaldeatranslator.translation.TranslationCore
import com.sebinis2011.chaldeatranslator.translation.TranslationInput
import com.sebinis2011.chaldeatranslator.translation.TranslationPipeline
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

private class Underlay(val bitmap: Bitmap, val left: Int, val top: Int)

private data class DetectedTextBlock(
    val text: String,
    val bounds: Rect,
    val backgroundColor: Int,
    val roiBounds: Rect,
    val backgroundPatch: Bitmap? = null,
    val underlay: Underlay? = null,
)

private data class ScreenBlockExtraction(
    val blocks: List<DetectedTextBlock>,
    val discardedAsCovered: Int,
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
    private val stableSubset = StableSubset()
    private val translationCache = object : LruCache<String, String>(500) {}
    private val captureEnabled = AtomicBoolean(false)
    private val frameChangeGate = FrameChangeGate()
    @Volatile private var ocrEngine: OcrEngine? = null
    @Volatile private var cachedTranslationPipeline: TranslationPipeline? = null
    // Fuentes de término ya conocidas (glosario integrado + usuario). Se usan
    // para no volver a proponer lo que ya está registrado al aprender.
    @Volatile private var knownTermSources: Set<String> = emptySet()

    private lateinit var windowManager: WindowManager
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private val mainHandler = Handler(Looper.getMainLooper())
    private val captureTick = Runnable { runCaptureTick() }
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var translationLayer: FrameLayout? = null
    private var overlayAlpha = 1f
    private var inFlightTexts: Set<String> = emptySet()
    // True once the running generation was cut short: its output is partial.
    private var generationAborted = false
    // Single-app capture (Android 14+) never contains our windows, so nothing has
    // to be hidden. There is no API for the user's choice: it is probed once.
    @Volatile private var overlayInCapture: Boolean? = null
    private var probeView: View? = null
    private var probesMissed = 0
    private var cleanStreamFrame: CaptureFrame? = null
    private val underOverlayGate = FrameChangeGate()
    private val overlayPresence = OverlayPresence()
    private val readingStabilizer = ReadingStabilizer()
    private val readPacer = ReadPacer()
    private var controlBubble: TextView? = null
    // Translated overlays are keyed by their source text, not by the OCR block
    // index: the block list composition can change between passes (a name plate
    // may appear or not, lines may split/merge), and an index-keyed overlay then
    // reuses a view for a different line, making the Spanish flash back to
    // Japanese while the scene is still.
    private val translatedViews = mutableMapOf<OverlayBlockKey, TextView>()
    private val translatedViewBounds = mutableMapOf<OverlayBlockKey, Rect>()
    private val translatedBackgrounds = mutableMapOf<OverlayBlockKey, Bitmap>()
    private val translatedSeenAt = mutableMapOf<OverlayBlockKey, Long>()
    @Volatile private var overlayBoundsSnapshot: List<Rect> = emptyList()
    @Volatile private var bubbleBoundsSnapshot: List<Rect> = emptyList()
    @Volatile private var overlayActive = false
    @Volatile private var lastCleanCaptureAt = 0L
    private var screenWidth = 0
    private var screenHeight = 0
    private var densityDpi = 0
    private var lastFrameAt = 0L
    private var candidateFingerprint = ""
    private var candidateCount = 0
    private var candidateBlocks: List<DetectedTextBlock> = emptyList()
    @Volatile private var lastTranslatedFingerprint = ""
    // Set when a fresh OCR reading is waiting for its stability confirmation.
    // Read on the capture (worker) thread and written on the main thread.
    @Volatile private var stabilityConfirmationNeeded = false
    private var lastStabilityConfirmAt = 0L
    @Volatile private var pendingTranslation: List<DetectedTextBlock>? = null
    @Volatile private var sourceMode = SOURCE_AUTO
    @Volatile private var captureLoopStarted = false
    // Fraction of the screen height skipped before the OCR crop. Loaded from
    // preferences so the capture window can be widened without rebuilding.
    @Volatile private var roiTopRatio = DEFAULT_ROI_TOP_RATIO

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
        getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_SERVICE_ACTIVE, true)
            .apply()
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
        sourceMode = getSharedPreferences(OCR_ENGINE_PREFS, MODE_PRIVATE)
            .getInt(PREF_SOURCE_MODE, SOURCE_AUTO)
            .takeIf { it in SOURCE_AUTO..SOURCE_JP } ?: SOURCE_AUTO
        roiTopRatio = getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE)
            .getFloat(PREF_ROI_TOP_RATIO, DEFAULT_ROI_TOP_RATIO)
            .coerceIn(0f, 0.8f)
        val metrics = resources.displayMetrics
        val (width, height) = currentScreenSize()
        screenWidth = width
        screenHeight = height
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
        // Pull loop instead of a push listener: every OCR pass reads a frame that
        // was captured with our own translation layer hidden.
        if (!captureLoopStarted) {
            captureLoopStarted = true
            worker.postDelayed(captureTick, FIRST_FRAME_DELAY_MS)
        }
    }

    private fun createImageReader(width: Int, height: Int): ImageReader =
        ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).also { reader ->
            // Frames are pulled by runCaptureTick; the listener only keeps the
            // surface alive. OCR must never run from a push callback because the
            // newest frame may still contain our own overlay.
            reader.setOnImageAvailableListener({ _ -> Unit }, worker)
        }

    /**
     * Capture cycle (worker thread). Self-capture guard: the translation layer is
     * hidden for a short settle window before the frame that is sent to OCR is
     * read, so the OCR never sees its own Spanish patches and the original game
     * text under them is visible again.
     *
     * A cheap luminance gate runs on the frame as the user sees it (overlay
     * visible) to avoid blinking the overlay on a still screen. While a
     * translation is shown only the pixels under it are watched, plus a rare
     * forced capture every [SAFETY_PEEK_MS].
     */
    private fun runCaptureTick() {
        try {
            val reader = imageReader
            if (!captureEnabled.get()) {
                reader?.acquireLatestImage()?.close()
                return
            }
            if (reader == null) return
            if (translationBusy.get()) {
                // Keep reading so the next dialogue is noticed, but sparingly: OCR
                // competes with the model for the CPU. Low-RAM phones never overlap them.
                if (isLowMemoryDevice(this)) return
                if (!readPacer.tapPending &&
                    SystemClock.elapsedRealtime() - lastFrameAt < BUSY_READ_INTERVAL_MS
                ) return
            }
            // Animated screens change on every frame: without pauses OCR runs
            // non-stop, heating the phone and taking CPU from the model.
            if (overlayInCapture != null && !readPacer.mayRead(
                    SystemClock.elapsedRealtime(), lastFrameAt, stabilityConfirmationNeeded
                )
            ) return
            if (!ocrBusy.compareAndSet(false, true)) return
            if (overlayInCapture == null) {
                ocrBusy.set(false)
                probeStream(reader)
                return
            }
            if (overlayInCapture == false) {
                runUnhiddenCapture(reader)
                return
            }
            var proceed = false
            try {
                proceed = shouldCaptureCleanFrame(reader)
            } finally {
                if (!proceed) ocrBusy.set(false)
            }
            if (proceed) hideOverlayThenCapture(CLEAN_CAPTURE_ATTEMPTS)
        } catch (_: Exception) {
            // A damaged tick must not terminate the capture loop.
        } finally {
            worker.postDelayed(captureTick, captureIntervalMs())
        }
    }

    private fun shouldCaptureCleanFrame(reader: ImageReader): Boolean {
        val now = SystemClock.elapsedRealtime()
        // Hiding the layer is visible as a blink: while a translation is shown it
        // happens only if the game pixels under it changed (they show through the
        // 80 % window), plus a rare safety look.
        val peekDue = overlayActive && now - lastCleanCaptureAt >= SAFETY_PEEK_MS
        val image = reader.acquireLatestImage()
            // A static screen produces no new frames: confirmations and peeks must
            // still run, and hiding the layer itself produces a fresh frame.
            ?: return peekDue || claimStabilityConfirmation()
        try {
            val roi = roiFor(image)
            val samples = sampleRoiLuminance(image, roi.left, roi.top, roi.width(), roi.height())
            val shown = overlayBoundsSnapshot.filter { it !in bubbleBoundsSnapshot }
            val changed = if (shown.isEmpty()) {
                frameChangeGate.shouldProcess(roi.width(), roi.height(), samples)
            } else {
                val area = Rect(shown.first()).apply { shown.forEach(::union) }
                area.intersect(0, 0, image.width, image.height) && underOverlayGate.shouldProcess(
                    area.width(), area.height(),
                    sampleRoiLuminance(image, area.left, area.top, area.width(), area.height()),
                )
            }
            return changed || peekDue || claimStabilityConfirmation()
        } finally {
            image.close()
        }
    }

    private fun probeStream(reader: ImageReader) {
        val view = probeView
        if (view == null) {
            reader.acquireLatestImage()?.close()
            mainHandler.post {
                val layer = translationLayer ?: return@post
                if (probeView != null) return@post
                probeView = View(this).also {
                    it.setBackgroundColor(0xFFFF00FF.toInt())
                    layer.addView(it, FrameLayout.LayoutParams(PROBE_PX, PROBE_PX, Gravity.CENTER))
                }
            }
            return
        }
        var seen = false
        reader.acquireLatestImage()?.let { image ->
            try {
                val plane = image.planes[0]
                val index = (image.height / 2) * plane.rowStride + (image.width / 2) * plane.pixelStride
                val red = plane.buffer.get(index).toInt() and 0xFF
                val green = plane.buffer.get(index + 1).toInt() and 0xFF
                val blue = plane.buffer.get(index + 2).toInt() and 0xFF
                seen = red > 150 && blue > 150 && green < 110
            } finally {
                image.close()
            }
        }
        if (!seen && ++probesMissed < PROBE_ATTEMPTS) return
        overlayInCapture = seen
        frameChangeGate.reset()
        mainHandler.post {
            translationLayer?.removeView(view)
            probeView = null
        }
        recordDiagnostic(
            if (seen) "Captura de pantalla completa: la capa se oculta al releer."
            else "Captura de una sola app: sin parpadeo."
        )
    }

    /** The stream only holds the game: read it directly and keep the last frame. */
    private fun runUnhiddenCapture(reader: ImageReader) {
        var changed = false
        reader.acquireLatestImage()?.let { image ->
            try {
                val roi = roiFor(image)
                val samples = sampleRoiLuminance(image, roi.left, roi.top, roi.width(), roi.height())
                changed = frameChangeGate.shouldProcess(roi.width(), roi.height(), samples)
                // A static screen sends no new images, so the confirmation pass needs this copy.
                if (changed || cleanStreamFrame == null) {
                    cleanStreamFrame?.bitmap?.recycle()
                    cleanStreamFrame = imageToRoiFrame(image, roi.left, roi.top, roi.width(), roi.height())
                }
            } finally {
                image.close()
            }
        }
        val last = cleanStreamFrame
        if (last != null && (changed || claimStabilityConfirmation())) {
            val copy = last.copy(bitmap = last.bitmap.copy(Bitmap.Config.ARGB_8888, false))
            lastFrameAt = SystemClock.elapsedRealtime()
            runOcr(copy)
        } else {
            ocrBusy.set(false)
        }
    }

    private fun roiFor(image: Image): Rect {
        // "Pantalla completa" reads edge to edge; dialogue modes trim the sides.
        val left = if (roiTopRatio == 0f) 0 else image.width / 10
        val top = (image.height * roiTopRatio).toInt().coerceIn(0, image.height - 1)
        return Rect(left, top, (image.width - left).coerceAtLeast(left + 1), image.height)
    }

    private fun hideOverlayThenCapture(attemptsLeft: Int) {
        mainHandler.post {
            try {
                translationLayer?.visibility = View.INVISIBLE
            } finally {
                // Give the compositor a short window to compose a frame without
                // our overlay (120 ms covers slow devices).
                worker.postDelayed({ grabCleanFrame(attemptsLeft) }, CAPTURE_SETTLE_MS)
            }
        }
    }

    private fun grabCleanFrame(attemptsLeft: Int) {
        var frame: CaptureFrame? = null
        var noFrameYet = false
        try {
            val image = imageReader?.acquireLatestImage()
            if (image == null) {
                noFrameYet = true
            } else {
                try {
                    val roi = roiFor(image)
                    frame = imageToRoiFrame(image, roi.left, roi.top, roi.width(), roi.height())
                } finally {
                    image.close()
                }
            }
        } catch (_: Exception) {
            frame?.bitmap?.recycle()
            frame = null
        }
        if (noFrameYet && attemptsLeft > 1) {
            worker.postDelayed({ grabCleanFrame(attemptsLeft - 1) }, CAPTURE_SETTLE_MS)
            return
        }
        val captured = frame
        mainHandler.post {
            try {
                translationLayer?.visibility = View.VISIBLE
            } finally {
                worker.post {
                    if (captured != null) {
                        val now = SystemClock.elapsedRealtime()
                        lastFrameAt = now
                        lastCleanCaptureAt = now
                        runOcr(captured)
                    } else {
                        ocrBusy.set(false)
                    }
                }
            }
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
    ): IntArray {
        val plane = image.planes.first()
        val buffer = plane.buffer
        val base = buffer.position()
        val samples = IntArray(SAMPLE_COLUMNS * SAMPLE_ROWS)
        for (row in 0 until SAMPLE_ROWS) {
            val y = top + ((row + 0.5f) * height / SAMPLE_ROWS).toInt().coerceAtMost(height - 1)
            for (column in 0 until SAMPLE_COLUMNS) {
                val x = left + ((column + 0.5f) * width / SAMPLE_COLUMNS).toInt().coerceAtMost(width - 1)
                // Average a small neighborhood instead of sampling one pixel.
                // This catches short typewriter glyph changes that fall between
                // sparse grid points while keeping the gate far cheaper than OCR.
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
                samples[row * SAMPLE_COLUMNS + column] = luminanceSum / sampleCount
            }
        }
        return samples
    }

    private fun resizeCapture(width: Int, height: Int) {
        worker.post {
            if (width == screenWidth && height == screenHeight) return@post
            try {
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
                underOverlayGate.reset()
                cleanStreamFrame = null
                candidateFingerprint = ""
                candidateCount = 0
                stabilityConfirmationNeeded = false
                // Old patches use the previous coordinates.
                mainHandler.post {
                    clearTranslatedViews()
                    lastTranslatedFingerprint = ""
                }
            } catch (_: Exception) {
                stopSelf()
            }
        }
    }

    /** Full display size, including system bars and cutouts. */
    private fun currentScreenSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }

    /** Android 13 and older do not report rotation through the projection callback. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (virtualDisplay == null) return
        val (width, height) = currentScreenSize()
        if (width > 0 && height > 0) resizeCapture(width, height)
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (Build.VERSION.SDK_INT < 34 || width <= 0 || height <= 0) return
            resizeCapture(width, height)
        }
    }

    /**
     * All language routes use the same open-source, on-device OCR stack.
     * The fusion engine falls back to PaddleOCR for Latin-only text; low-RAM
     * devices select PaddleOCR alone so only one OCR session stays resident.
     */
    private fun engineFor(mode: Int): Pair<OcrEngine?, List<String>> {
        val language = if (mode == SOURCE_NA) LANGUAGE_HINT_EN else LANGUAGE_HINT_JA
        return ocrEngine to listOf(language)
    }

    private fun runOcr(frame: CaptureFrame) {
        val (engine, languageTags) = engineFor(sourceMode)
        if (engine == null) {
            frame.bitmap.recycle()
            ocrBusy.set(false)
            return
        }
        scope.launch(Dispatchers.Default) {
            try {
                val result = engine.recognize(
                    OcrInput(frame.bitmap),
                    OcrOptions(
                        languageTags = languageTags,
                        maxRegions = maxBlocksPerFrame(),
                        writingDirection = dev.chaldea.ocr.OcrWritingDirection.AUTO,
                    )
                )
                val extraction = extractScreenBlocks(result, frame)
                recordDiagnostic(
                    "OCR: ${result.regions.size} regiones · ${extraction.blocks.size} bloques · " +
                        "${result.processingTimeMillis ?: -1} ms · " +
                        scriptCounts(result.regions.map { it.text })
                )
                learnTermsFromScreen(result.regions.map { it.text })
                withContext(Dispatchers.Main.immediate) {
                    // Empty OCR results are meaningful: after two stable frames they
                    // retire stale translations from the previous dialogue.
                    acceptOcrBlocks(extraction, frame)
                }
            } catch (error: Exception) {
                val detail = error.message ?: error.javaClass.simpleName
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

    /**
     * Aprende términos desde el texto OCR de la pantalla. Solo propone
     * candidatos de forma local (sin inferencia) y los guarda como pendientes;
     * el usuario los confirma o los descarta en la pantalla Glosario.
     */
    private suspend fun learnTermsFromScreen(texts: List<String>) {
        if (!ChaldeaPrefs.learnTerms(this)) return
        val candidates = runCatching {
            TermCandidateExtractor.extract(texts, knownTermSources)
        }.getOrDefault(emptyList())
        if (candidates.isEmpty()) return
        withContext(Dispatchers.IO) { UserGlossary.recordCandidates(this@FloatingTranslatorService, candidates) }
    }

    /** Script counters only; never logs screen content. */
    private fun scriptCounts(texts: List<String>): String {
        val counts = texts.groupingBy { LanguageHeuristics.dominantScript(it) ?: "?" }.eachCount()
        return counts.entries.sortedBy { it.key }.joinToString(" ") { "${it.key}=${it.value}" }
    }

    private fun extractScreenBlocks(result: OcrResult, frame: CaptureFrame): ScreenBlockExtraction {
        val dialogueCandidates = GameTextLayout.withoutRuby(result.regions).filter { region ->
            region.text.trim().length >= MIN_BLOCK_LENGTH &&
                if (roiTopRatio == 0f) GameTextLayout.isScreenText(region.text)
                else GameTextLayout.classify(region, result.imageWidth, result.imageHeight) != GameTextKind.UI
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
        // Frames are captured with the translation layer hidden; only the bubble is visible.
        val overlayRects = bubbleBoundsSnapshot
        var discardedAsCovered = 0
        val blocks = screenRegions.mapNotNull { region ->
            val bounds = Rect(
                region.bounds.left, region.bounds.top, region.bounds.right, region.bounds.bottom
            )
            if (bounds.isEmpty) null
            else if (isCoveredByOverlay(bounds, overlayRects)) {
                discardedAsCovered++
                null
            } else {
                // Include the antialiased outline and a narrow context ring.
                val padding = (minOf(bounds.width(), bounds.height()) / 8).coerceIn(3, 8)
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
        }.let { detected ->
            // Rows top→bottom, left→right; vertical columns (tategaki) right→left.
            ReadingOrderSorter.sort(detected) { IntBox(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom) }
        }
        return ScreenBlockExtraction(blocks = blocks, discardedAsCovered = discardedAsCovered)
    }

    /**
     * True when an existing translation overlay already covers most of [bounds].
     *
     * Requiring substantial overlap (instead of any intersection) stops an
     * adjacent translation from discarding a fresh, only-slightly-overlapping
     * dialogue line. That partial-overlap discard was a major cause of FGO
     * dialogues being translated one fragment at a time.
     */
    private fun isCoveredByOverlay(bounds: Rect, overlays: List<Rect>): Boolean {
        val area = bounds.width().toLong() * bounds.height().toLong()
        if (area <= 0L) return true
        overlays.forEach { overlay ->
            val intersection = Rect(bounds)
            if (intersection.intersect(overlay)) {
                val covered = intersection.width().toLong() * intersection.height().toLong()
                if (covered * 10L >= area * 7L) return true
            }
        }
        return false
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
        bubbleBoundsSnapshot = bounds.map { Rect(it) }
        translatedViewBounds.values.forEach { bounds += Rect(it) }
        overlayBoundsSnapshot = bounds
        overlayActive = translatedViewBounds.isNotEmpty()
    }

    private fun acceptOcrBlocks(extraction: ScreenBlockExtraction, frame: CaptureFrame) {
        val sourceBitmap = frame.bitmap
        val readings = extraction.blocks.map { block ->
            ReadingStabilizer.Reading(
                block.text,
                IntBox(block.bounds.left, block.bounds.top, block.bounds.right, block.bounds.bottom),
            )
        }
        val blocks = extraction.blocks.zip(readingStabilizer.stabilize(readings)) { block, stable ->
            block.copy(
                text = stable.text,
                bounds = Rect(stable.box.left, stable.box.top, stable.box.right, stable.box.bottom),
            )
        }
        // Everything the OCR detected was already hidden under our own overlay.
        // That is not an empty dialogue: keep the current translation instead of
        // wiping it (which used to make the Spanish text vanish and reappear).
        if (blocks.isEmpty() && extraction.discardedAsCovered > 0 && translatedViews.isNotEmpty()) {
            candidateFingerprint = ""
            candidateCount = 0
            candidateBlocks = emptyList()
            stabilityConfirmationNeeded = false
            readPacer.onReading(ReadPacer.Reading.SAME)
            return
        }
        val gone = overlayPresence.update(translatedViews.keys, blocks.map(::overlayKey))
        if (gone.isNotEmpty()) {
            gone.forEach(::removeTranslatedView)
            // If the previous scene comes back it has to be drawn again.
            lastTranslatedFingerprint = ""
            refreshOverlayBounds()
        }
        var fingerprint = blocks.joinToString("\n") { overlayKey(it).toString() }
        val repeated = fingerprint == candidateFingerprint
        val steadyKeys = stableSubset.onReading(blocks.map(::overlayKey), repeated)
        if (repeated) {
            candidateCount++
            candidateBlocks = blocks
        } else {
            candidateFingerprint = fingerprint
            candidateBlocks = blocks
            candidateCount = 1
        }

        // Full screen only: do not let one restless fragment hold back the rest.
        if (roiTopRatio == 0f && !repeated && steadyKeys.isNotEmpty()) {
            candidateBlocks = blocks.filter { overlayKey(it) in steadyKeys }
            fingerprint = candidateBlocks.joinToString("\n") { overlayKey(it).toString() }
            candidateCount = STABLE_FRAMES
        }

        readPacer.onReading(
            when {
                fingerprint == lastTranslatedFingerprint -> ReadPacer.Reading.SAME
                candidateCount < STABLE_FRAMES -> ReadPacer.Reading.UNSTABLE
                else -> ReadPacer.Reading.NEW
            }
        )

        if (candidateCount >= STABLE_FRAMES && fingerprint != lastTranslatedFingerprint) {
            stabilityConfirmationNeeded = false
            // Lines that did not change keep their patch. Patches whose line is gone
            // (two identical readings) are removed now: translating the new text can
            // take seconds and the old Spanish must not cover it meanwhile.
            removeOutdatedViews(candidateBlocks.mapTo(HashSet(), ::overlayKey))
            pendingTranslation?.forEach { block ->
                block.backgroundPatch?.let { if (!it.isRecycled) it.recycle() }
            }
            // What lies under the patches, to cancel the bleed-through of a
            // translucent window. Shared by every block of this screen.
            val underlay = if (overlayAlpha < 1f) {
                sourceBitmap.copy(Bitmap.Config.ARGB_8888, false)
                    ?.let { Underlay(it, frame.roiLeft, frame.roiTop) }
            } else {
                null
            }
            // A different dialogue: cut the generation of the one that left the screen.
            if (translationBusy.get() && candidateBlocks.none { it.text in inFlightTexts }) {
                generationAborted = true
                scope.launch { ChaldeaRuntime.engine.cancel() }
            }
            pendingTranslation = candidateBlocks.map { block ->
                DetectedTextBlock(
                    text = block.text,
                    bounds = Rect(block.bounds),
                    backgroundColor = block.backgroundColor,
                    roiBounds = Rect(block.roiBounds),
                    // Reconstruct only after the same OCR layout is stable.
                    backgroundPatch = TextBackgroundRestorer.restore(
                        sourceBitmap, block.roiBounds, block.backgroundColor
                    ),
                    underlay = underlay,
                )
            }
            startPendingTranslation()
        } else if (blocks.isNotEmpty() && fingerprint != lastTranslatedFingerprint) {
            // One reading is not enough yet: ask the capture loop for a second,
            // identical pass even though the screen may be static.
            stabilityConfirmationNeeded = true
        }
    }

    /**
     * A single OCR reading is never translated on its own: two identical
     * readings confirm the line is not mid-animation. The frame gate, however,
     * skips OCR entirely while the screen is unchanged, so a *static* FGO
     * dialogue would only ever be read once and stay untranslated (the
     * diagnostics stall at "OCR: N regiones · M bloques").
     *
     * When a fresh reading is waiting, allow exactly one extra OCR pass of the
     * same frame to reach the second reading. It is throttled so a static screen
     * is confirmed at most every [STABILITY_CONFIRM_INTERVAL_MS].
     */
    private fun claimStabilityConfirmation(): Boolean {
        if (!stabilityConfirmationNeeded) return false
        val now = SystemClock.elapsedRealtime()
        if (now - lastStabilityConfirmAt < STABILITY_CONFIRM_INTERVAL_MS) return false
        lastStabilityConfirmAt = now
        stabilityConfirmationNeeded = false
        return true
    }

    private fun startPendingTranslation() {
        if (!translationBusy.compareAndSet(false, true)) return
        scope.launch {
            var modelEngine: com.sebinis2011.chaldeatranslator.inference.InferenceEngine? = null
            var ocrReleasedForTranslation = false
            try {
                while (true) {
                    val blocks = pendingTranslation ?: break
                    pendingTranslation = null
                    val fingerprint = blocks.joinToString("\n") { overlayKey(it).toString() }
                    if (fingerprint == lastTranslatedFingerprint) {
                        releaseUnrenderedPatches(blocks)
                        continue
                    }

                    // Pantalla sin texto: retirar parches sin cargar el GGUF ni soltar el OCR.
                    if (blocks.isEmpty()) {
                        lastTranslatedFingerprint = fingerprint
                        removeStaleTranslatedViews(blocks)
                        controlBubble?.text = if (captureEnabled.get()) "CC" else "Ⅱ"
                        continue
                    }

                    controlBubble?.text = "…"
                    recordTranslationDiagnostic("Traducción solicitada: ${blocks.size} bloque(s). Preparando motor…")

                    val engine = ChaldeaRuntime.engine
                    modelEngine = engine
                    val model = resolveModelFile()
                    check(model.isFile && model.length() > 0L) {
                        "No se encontró el GGUF. Importa el modelo en ChaldeaTranslator."
                    }
                    if (!engine.runtimeInfo().modelLoaded) {
                        if (!ocrReleasedForTranslation && isLowMemoryDevice(this@FloatingTranslatorService)) {
                            // FGO is still running underneath this overlay. Release
                            // OCR before mapping the GGUF so two inference engines
                            // are never resident together.
                            val oldOcr = ocrEngine
                            ocrEngine = null
                            withContext(Dispatchers.IO) { oldOcr?.close() }
                            ocrReleasedForTranslation = true
                            ensureLowMemoryHeadroom(model)
                        }
                        recordTranslationDiagnostic("Cargando modelo GGUF: ${model.name}…")
                        withContext(Dispatchers.IO) { engine.loadModel(model) }
                    }
                    val pipeline = cachedTranslationPipeline ?: run {
                        val glossary = withContext(Dispatchers.IO) {
                            UserGlossary.loadMerged(this@FloatingTranslatorService)
                        }
                        val atlasNames = withContext(Dispatchers.IO) {
                            GlossaryLoader.loadAtlasNames(this@FloatingTranslatorService)
                        }
                        TranslationPipeline(engine, glossary, atlasNames, compactPrompt = true).also {
                            cachedTranslationPipeline = it
                        }
                    }
                    // Corrección OCR previa opcional (desactivada por defecto por
                    // coste de inferencia). Si está activa, se limpia cada bloque
                    // antes de traducir; la barrera del corrector conserva el texto
                    // original cuando la corrección no es fiable.
                    val translationBlocks = if (ChaldeaPrefs.correctOcr(this@FloatingTranslatorService)) {
                        blocks.map { block ->
                            val cleaned = runCatching {
                                withContext(Dispatchers.Default) { pipeline.correctOcr(block.text) }
                            }.getOrDefault(block.text)
                            block.copy(text = cleaned)
                        }
                    } else {
                        blocks
                    }
                    var renderedTranslations = 0
                    var failedTranslations = 0
                    var superseded = false
                    // Known labels and cached lines show at once; then the dialogue
                    // (lower screen, longest first), and menus last.
                    val known = withContext(Dispatchers.Default) {
                        translationBlocks.map { block ->
                            translationCache.get(sourceMode.toString() + "|" + block.text)
                                ?: pipeline.instant(block.text)
                        }
                    }
                    val order = translationBlocks.indices.sortedWith(
                        compareBy<Int>(
                            { known[it] == null },
                            { blocks[it].bounds.centerY() < screenHeight / 2 },
                        ).thenByDescending { translationBlocks[it].text.length }
                    )
                    for (index in order) {
                        val block = translationBlocks[index]
                        // The player moved on: finish with this screen and take the new one.
                        if (isSuperseded(fingerprint)) {
                            superseded = true
                            break
                        }
                        val cacheKey = sourceMode.toString() + "|" + block.text
                        inFlightTexts = blocks.mapTo(HashSet()) { it.text }
                        generationAborted = false
                        engine.resume()
                        val cached = known[index]
                        val translated = try {
                            cached ?: withContext(Dispatchers.IO) {
                                val budget = TranslationCore.outputTokenBudget(block.text)
                                val startedAt = SystemClock.elapsedRealtime()
                                pipeline.translate(
                                    TranslationInput(
                                        text = block.text,
                                        maxTokens = budget
                                    )
                                ).translation.also {
                                    recordTranslationTiming("línea", startedAt, budget)
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            if (!generationAborted) failedTranslations++
                            recordTranslationDiagnostic(
                                "Error en un bloque: ${error.message ?: error.javaClass.simpleName}"
                            )
                            ""
                        }
                        if (cached == null && !generationAborted && translated.isNotBlank()) translationCache.put(cacheKey, translated)
                        if (translated.isNotBlank() && !generationAborted && !isSuperseded(fingerprint)) {
                            renderedTranslations++
                            block.backgroundPatch?.takeUnless { it.isRecycled }?.let { patch ->
                                val source = blocks[index].bounds
                                val nextTop = blocks.map { it.bounds }
                                    .filter { it.top >= source.bottom - source.height() / 4 &&
                                        it.left < source.right && it.right > source.left }
                                    .minOfOrNull { it.top }
                                showTranslatedBlock(blocks[index], translated, patch, nextTop)
                            }
                        }
                    }
                    if (superseded || isSuperseded(fingerprint)) {
                        releaseUnrenderedPatches(blocks)
                        continue
                    }
                    if (renderedTranslations > 0) {
                        recordTranslationDiagnostic(
                            "Traducción OK: $renderedTranslations de ${translationBlocks.size} bloque(s)."
                        )
                    } else {
                        recordTranslationDiagnostic(
                            "Traducción sin texto: el motor no devolvió nada para ${translationBlocks.size} bloque(s)."
                        )
                    }

                    // The newest stable frame always wins: a later batch overwrites
                    // these views, so it is safe to finish the whole dialogue here
                    // instead of aborting mid-batch when the scene keeps animating.
                    // With failures the same screen is tried again; good lines come from cache.
                    if (failedTranslations == 0) lastTranslatedFingerprint = fingerprint
                    controlBubble?.text = when {
                        failedTranslations > 0 -> "!"
                        captureEnabled.get() -> "CC"
                        else -> "Ⅱ"
                    }
                    removeStaleTranslatedViews(blocks)
                    releaseUnrenderedPatches(blocks)
                }
            } catch (error: Exception) {
                val detail = error.message ?: error.javaClass.simpleName
                recordTranslationDiagnostic("Error de traducción: $detail")
                controlBubble?.text = "!"
                controlBubble?.contentDescription = "Error de traducción: $detail"
            } finally {
                // Reloading the GGUF for every line takes far longer than a dialogue
                // stays on screen, so only low-RAM phones unload it here.
                withContext(NonCancellable + Dispatchers.IO) {
                    if (isLowMemoryDevice(this@FloatingTranslatorService)) runCatching {
                        if (modelEngine?.runtimeInfo()?.modelLoaded == true) modelEngine?.unloadModel()
                    }
                }
                if (ocrReleasedForTranslation && captureEnabled.get()) {
                    runCatching {
                        withContext(NonCancellable) {
                            ocrEngine = createOcrEngine(selectedOcrEngine())
                        }
                        recordDiagnostic("OCR restaurado tras liberar el GGUF para ahorrar memoria.")
                    }.onFailure { error ->
                        recordDiagnostic("No se pudo restaurar OCR: ${error.message ?: error.javaClass.simpleName}")
                    }
                }
                translationBusy.set(false)
                if (pendingTranslation != null) startPendingTranslation()
            }
        }
    }

    /** True when a different screen is waiting; a re-read of the same one is dropped. */
    private fun isSuperseded(current: String): Boolean {
        val next = pendingTranslation ?: return false
        if (next.joinToString("\n") { overlayKey(it).toString() } != current) return true
        pendingTranslation = null
        releaseUnrenderedPatches(next)
        return false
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
        sourceBlock: DetectedTextBlock,
        translated: String,
        backgroundPatch: Bitmap,
        nextTop: Int? = null,
    ) {
        val layer = translationLayer ?: return
        // Overlay identity must use the original OCR text, not the optional
        // corrected text sent to the translator. Stale-view cleanup uses the
        // original blocks too; mixing the two identities makes a valid overlay
        // look stale and removes it after the grace period.
        val sourceBounds = sourceBlock.bounds
        val backgroundColor = sourceBlock.backgroundColor
        val key = overlayKey(sourceBlock)
        val view = translatedViews.getOrPut(key) {
            TextView(this).apply {
                gravity = Gravity.TOP or Gravity.START
                includeFontPadding = false
            }.also { layer.addView(it) }
        }

        view.text = translated
        // Same place and letter size as the game's own lines.
        val lines = sourceBlock.text.count { it == '\n' } + 1
        val pitch = sourceBounds.height().toFloat() / lines
        val column = IntBox(sourceBounds.left, sourceBounds.top, sourceBounds.right, sourceBounds.bottom)
        val vertical = VerticalTextLayout.isVertical(column, sourceBlock.text)
        val glyph = if (vertical) VerticalTextLayout.glyphSize(column, sourceBlock.text)
            else pitch * if (lines == 1) 0.75f else 0.66f
        val top = sourceBounds.top
        val maxWidth = maxOf(sourceBounds.width(), screenWidth * 9 / 10 - sourceBounds.left)
        val maxHeight = maxOf(sourceBounds.height(), (nextTop ?: screenHeight) - top)
        val minSize = AUTOSIZE_MIN_SP * resources.displayMetrics.scaledDensity
        var size = maxOf(glyph, minSize)
        var width: Int
        var height: Int
        while (true) {
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            view.setLineSpacing(if (lines > 1) maxOf(0f, pitch - view.paint.fontSpacing) * size / glyph else 0f, 1f)
            view.setPadding(dp(2), if (vertical) 0 else maxOf(0f, (pitch - size) / 2).toInt(), dp(2), 0)
            val wanted = translated.lines().maxOf { view.paint.measureText(it) }.toInt() + dp(8)
            width = if (vertical) VerticalTextLayout.width(column, wanted, screenWidth)
                else wanted.coerceIn(sourceBounds.width(), maxWidth)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            height = maxOf(sourceBounds.height(), view.measuredHeight)
            if (height <= maxHeight || size <= minSize) break
            size -= 2f
        }
        val left = if (vertical) VerticalTextLayout.left(column, width, screenWidth) else sourceBounds.left
        val luminance = 0.2126 * android.graphics.Color.red(backgroundColor) +
            0.7152 * android.graphics.Color.green(backgroundColor) +
            0.0722 * android.graphics.Color.blue(backgroundColor)
        view.setTextColor(if (luminance < 145) 0xFFFFFFFF.toInt() else 0xFF171717.toInt())
        view.setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), if (luminance < 145) 0xFF000000.toInt() else 0x00000000)
        val previousPatch = translatedBackgrounds[key]
        // Draw the locally reconstructed game pixels of the source line beneath
        // the Spanish text; the room the longer translation needs is filled with
        // the sampled panel colour so nothing of the game shows through it.
        val cover = sourceBlock.underlay
            ?.let { compensatedBackground(it, sourceBounds, sourceBounds, backgroundPatch, backgroundColor) }
            ?: PatchBackgroundDrawable(backgroundPatch, backgroundColor)
        // Paint only where the Japanese was; the rest of the panel stays untouched.
        view.background = LayerDrawable(arrayOf(cover)).apply {
            setLayerSize(0, sourceBounds.width(), sourceBounds.height())
            setLayerGravity(0, Gravity.TOP or Gravity.START)
            setLayerInsetLeft(0, sourceBounds.left - left)
        }
        translatedBackgrounds[key] = backgroundPatch
        if (previousPatch !== backgroundPatch && previousPatch?.isRecycled == false) {
            previousPatch.recycle()
        }
        val params = FrameLayout.LayoutParams(width, height).apply {
            leftMargin = left
            topMargin = top
        }
        view.layoutParams = params
        translatedViewBounds[key] = Rect(left, top, left + width, top + height)
        // Remember when this overlay was last refreshed so a single failed OCR
        // reading cannot tear it down while the underlying dialogue is still.
        translatedSeenAt[key] = SystemClock.elapsedRealtime()
        refreshOverlayBounds()
    }

    private fun compensatedBackground(
        underlay: Underlay,
        source: Rect,
        area: Rect,
        patch: Bitmap,
        fillColor: Int,
    ): BitmapDrawable {
        val output = Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888)
        Canvas(output).apply {
            drawColor(fillColor or (0xFF shl 24))
            drawBitmap(patch, (source.left - area.left).toFloat(), (source.top - area.top).toFloat(), null)
        }
        val pixels = IntArray(output.width * output.height)
        output.getPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
        val under = underlay.bitmap
        val shared = Rect(area)
        if (shared.intersect(underlay.left, underlay.top, underlay.left + under.width, underlay.top + under.height)) {
            val below = IntArray(shared.width() * shared.height())
            under.getPixels(
                below, 0, shared.width(),
                shared.left - underlay.left, shared.top - underlay.top,
                shared.width(), shared.height(),
            )
            for (y in 0 until shared.height()) {
                val row = (shared.top - area.top + y) * output.width + shared.left - area.left
                for (x in 0 until shared.width()) {
                    pixels[row + x] = GhostCompensation.pixel(pixels[row + x], below[y * shared.width() + x], overlayAlpha)
                }
            }
        }
        output.setPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
        return BitmapDrawable(resources, output)
    }

    private fun overlayKey(block: DetectedTextBlock): OverlayBlockKey =
        OverlayBlockIdentity.key(
            block.text,
            IntBox(block.bounds.left, block.bounds.top, block.bounds.right, block.bounds.bottom),
        )

    private fun removeOutdatedViews(validKeys: Set<OverlayBlockKey>) {
        val outdated = translatedViews.keys.filter { it !in validKeys }
        if (outdated.isEmpty()) return
        outdated.forEach(::removeTranslatedView)
        // If the previous scene comes back it has to be drawn again.
        lastTranslatedFingerprint = ""
        refreshOverlayBounds()
    }

    private fun removeTranslatedView(key: OverlayBlockKey) {
        translatedViews.remove(key)?.let { view -> translationLayer?.removeView(view) }
        translatedViewBounds.remove(key)
        translatedBackgrounds.remove(key)?.let { if (!it.isRecycled) it.recycle() }
        translatedSeenAt.remove(key)
    }

    private fun removeStaleTranslatedViews(validBlocks: List<DetectedTextBlock>) {
        val validKeys = validBlocks.mapTo(HashSet(), ::overlayKey)
        val now = SystemClock.elapsedRealtime()
        // Keep an overlay whose source line was not read this pass until it has
        // been missing for longer than the grace window: a single dropped OCR
        // reading must not make the Spanish flash back to Japanese.
        val staleKeys = translatedViews.keys.filter { key ->
            key !in validKeys &&
                now - (translatedSeenAt[key] ?: now) >= TRANSLATED_OVERLAY_GRACE_MS
        }
        staleKeys.forEach(::removeTranslatedView)
        refreshOverlayBounds()
    }

    private fun clearTranslatedViews() {
        readingStabilizer.reset()
        translatedViews.values.forEach { translationLayer?.removeView(it) }
        translatedViews.clear()
        translatedViewBounds.clear()
        translatedBackgrounds.values.forEach { if (!it.isRecycled) it.recycle() }
        translatedBackgrounds.clear()
        translatedSeenAt.clear()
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
        // Window origin must match capture coordinates: cover cutouts and system bars.
        translationParams.flags = translationParams.flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        translationParams.gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= 28) {
            translationParams.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= 30) translationParams.fitInsetsTypes = 0
        // Android 12+ blocks taps that pass through a more opaque overlay.
        if (Build.VERSION.SDK_INT >= 31) {
            translationParams.alpha = getSystemService(android.hardware.input.InputManager::class.java)
                .maximumObscuringOpacityForTouch
        }
        overlayAlpha = translationParams.alpha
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
            // Taps on the game arrive here as "outside" events, without coordinates.
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    readPacer.onTap(SystemClock.elapsedRealtime())
                }
                false
            }
        }
        controlBubble = bubble
        val bubbleParams = WindowManager.LayoutParams(
            dp(BUBBLE_SIZE_DP),
            dp(BUBBLE_SIZE_DP),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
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
                val sharedEngine = ChaldeaRuntime.engine
                if (sharedEngine.runtimeInfo().modelLoaded) {
                    withContext(Dispatchers.IO) { sharedEngine.unloadModel() }
                }
                ocrEngine?.close()
                ocrEngine = createOcrEngine(selectedOcrEngine())
                // Load the GGUF only after the first stable dialogue arrives.
                // The translator can capture and inspect OCR without reserving
                // the much larger language-model memory upfront.
                captureEnabled.set(true)
                controlBubble?.text = "CC"
                // Instantánea de las fuentes conocidas para filtrar lo que ya
                // está en el glosario al proponer términos nuevos.
                knownTermSources = withContext(Dispatchers.IO) {
                    UserGlossary.knownSources(this@FloatingTranslatorService)
                }
                recordDiagnostic("OCR (${ocrEngine?.engineId}) y motor local listos. Captura activa.")
                recordTranslationDiagnostic("OCR listo. El modelo ${resolveModelFile().name} se cargará cuando aparezca un diálogo estable.")
            } catch (error: Exception) {
                val detail = error.message ?: error.javaClass.simpleName
                recordDiagnostic("Error al preparar modelos: $detail")
                recordTranslationDiagnostic("Error al preparar modelos: $detail")
                controlBubble?.text = "!"
                controlBubble?.contentDescription = detail
            }
        }
    }

    private fun selectedOcrEngine(): String {
        // Avoid keeping Meiki and Paddle sessions resident on Android Go / low-RAM.
        if (isLowMemoryDevice(this)) return OCR_ENGINE_PADDLE
        return getSharedPreferences(OCR_ENGINE_PREFS, MODE_PRIVATE)
            .getString(PREF_OCR_ENGINE, defaultOcrEngine(this))
            ?: defaultOcrEngine(this)
    }

    /**
     * Builds the OCR engine from the persisted selection. The fused engine runs
     * MeikiOCR first with PaddleOCR as a secondary opinion; if MeikiOCR cannot be
     * prepared (for example, a failed model download), it degrades to PaddleOCR-only
     * so translation keeps working.
     */
    private suspend fun createOcrEngine(selection: String): OcrEngine {
        if (selection == OCR_ENGINE_PADDLE) return PaddleOcrModelManager.createEngine(this)
        return try {
            val meiki = MeikiOcrModelManager.createEngine(this)
            try {
                FusionOcrEngine(meiki, PaddleOcrModelManager.createEngine(this))
            } catch (error: Throwable) {
                meiki.close()
                throw error
            }
        } catch (error: Exception) {
            recordDiagnostic(
                "MeikiOCR no disponible; usando PaddleOCR: ${error.message ?: error.javaClass.simpleName}"
            )
            PaddleOcrModelManager.createEngine(this)
        }
    }

    /** Resolves the active model file from the persisted catalog selection. */
    private fun resolveModelFile(): java.io.File {
        val prefs = getSharedPreferences(ModelSelection.PREFS, MODE_PRIVATE)
        return ModelSelection.resolveModelFile(
            modelsDir = java.io.File(filesDir, "models"),
            selectedId = prefs.getString(ModelSelection.KEY_MODEL_ID, null)
                ?: ModelCatalog.defaultIdForLowMemory(isLowMemoryDevice(this)),
            savedPath = prefs.getString(ModelSelection.KEY_MODEL_PATH, null),
        )
    }

    /**
     * Prevents a low-RAM phone from asking the OS to kill the process while a
     * large GGUF is being mapped. The OCR session has already been released
     * when this check runs, leaving a small allowance for the context/runtime.
     */
    private fun ensureLowMemoryHeadroom(model: java.io.File) {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val required = model.length() + LOW_RAM_MODEL_HEADROOM_BYTES
        check(memory.availMem >= required) {
            "RAM libre insuficiente para ${model.name}. Se necesitan aproximadamente " +
                "${required / (1024 * 1024)} MB libres. Prueba Qwen2.5 0.5B Q4_0, cierra otras apps o elige un GGUF más pequeño."
        }
    }

    private fun recordDiagnostic(message: String) {
        getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
            .putString(DIAGNOSTICS_LAST_STATUS, message)
            .putLong(DIAGNOSTICS_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    /**
     * Estado del último intento de traducción, en su propia clave para que el
     * aviso de OCR (que se reescribe en cada fotograma) no lo tape y así poder
     * ver si la traducción se ejecuta, qué devuelve o por qué falla.
     */
    private fun recordTranslationDiagnostic(message: String) {
        getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
            .putString(DIAGNOSTICS_LAST_TRANSLATION, message)
            .putLong(DIAGNOSTICS_TRANSLATION_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    private fun recordTranslationTiming(label: String, startedAt: Long, tokenBudget: Int) {
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        recordTranslationDiagnostic("Traducción $label: ${elapsed} ms (presupuesto ${tokenBudget} tokens).")
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        captureEnabled.set(false)
        getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_SERVICE_ACTIVE, false)
            .apply()
        worker.removeCallbacksAndMessages(null)
        mainHandler.removeCallbacksAndMessages(null)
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
        cleanStreamFrame = null
        // Cancel service work first, then release ONNX sessions off the main thread.
        scope.cancel()
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { ChaldeaRuntime.engine.unloadModel() }
        }
        val engineToClose = ocrEngine
        ocrEngine = null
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

    private fun captureIntervalMs(): Long =
        if (isLowMemoryDevice(this)) LOW_RAM_FRAME_INTERVAL_MS else FRAME_INTERVAL_MS

    private fun maxBlocksPerFrame(): Int =
        if (isLowMemoryDevice(this)) LOW_RAM_MAX_BLOCKS_PER_FRAME else MAX_BLOCKS_PER_FRAME


    companion object {
        const val ACTION_STOP = "com.sebinis2011.chaldeatranslator.STOP_FLOATING_TRANSLATOR"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val CHANNEL_ID = "chaldea_floating_translator"
        private const val NOTIFICATION_ID = 7312
        private const val FRAME_INTERVAL_MS = 400L
        private const val LOW_RAM_FRAME_INTERVAL_MS = 900L
        private const val FIRST_FRAME_DELAY_MS = 600L
        // Compositor settle time after hiding the translation layer, before the
        // frame that is sent to OCR is read.
        private const val CAPTURE_SETTLE_MS = 120L
        private const val CLEAN_CAPTURE_ATTEMPTS = 3
        // While a translation is visible, the longest wait before a forced re-read.
        private const val SAFETY_PEEK_MS = 30_000L
        private const val BUSY_READ_INTERVAL_MS = 3_000L
        private const val PROBE_PX = 32
        private const val PROBE_ATTEMPTS = 3
        private const val LANGUAGE_HINT_EN = "en"
        private const val LANGUAGE_HINT_JA = "ja"
        private const val AUTOSIZE_MIN_SP = 9
        // Lower 65% of the screen by default: covers the FGO dialogue box while
        // skipping most UI. Widened via the "roi_top_ratio" preference.
        const val DEFAULT_ROI_TOP_RATIO = 0f
        const val PREF_ROI_TOP_RATIO = "roi_top_ratio"
        private const val SAMPLE_COLUMNS = 32
        private const val SAMPLE_ROWS = 24
        private const val STABLE_FRAMES = 2
        // Minimum gap between two stability-confirmation OCR passes on a static
        // screen, so a still dialogue is confirmed promptly without re-scanning
        // the frame on every captured image.
        private const val STABILITY_CONFIRM_INTERVAL_MS = 250L
        // How long a translated overlay survives after its source line stops
        // being read, so a transient OCR miss on a still dialogue does not make
        // the Spanish text blink back to Japanese.
        private const val TRANSLATED_OVERLAY_GRACE_MS = 2000L
        private const val SOURCE_AUTO = 0
        private const val SOURCE_NA = 1
        private const val SOURCE_JP = 2
        private const val MIN_BLOCK_LENGTH = 1
        private const val MAX_BLOCKS_PER_FRAME = 64
        private const val LOW_RAM_MAX_BLOCKS_PER_FRAME = 20
        private const val BUBBLE_SIZE_DP = 42
        const val DIAGNOSTICS_PREFS = "chaldea_diagnostics"
        const val DIAGNOSTICS_LAST_STATUS = "last_status"
        const val DIAGNOSTICS_UPDATED_AT = "updated_at"
        // Estado del último intento de traducción, en su propia clave para que
        // el aviso de OCR (reescrito en cada fotograma) no lo tape.
        const val DIAGNOSTICS_LAST_TRANSLATION = "last_translation"
        const val DIAGNOSTICS_TRANSLATION_UPDATED_AT = "translation_updated_at"
        const val PREF_SERVICE_ACTIVE = "floating_service_active"
        // OCR engine selection (see SettingsScreen). Low-RAM defaults to Paddle-only.
        const val OCR_ENGINE_PREFS = "chaldea_ocr"
        const val PREF_OCR_ENGINE = "ocr_engine"
        // Screen language: 0 auto, 1 English (NA), 2 Japanese.
        const val PREF_SOURCE_MODE = "source_mode"
        const val OCR_ENGINE_FUSION = "fusion"
        const val OCR_ENGINE_PADDLE = "paddle"
        private const val LOW_RAM_MODEL_HEADROOM_BYTES = 64L * 1024L * 1024L

        fun isLowMemoryDevice(context: Context): Boolean =
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
                ?.isLowRamDevice == true

        fun defaultOcrEngine(context: Context): String =
            if (isLowMemoryDevice(context)) OCR_ENGINE_PADDLE else OCR_ENGINE_FUSION
    }
}
