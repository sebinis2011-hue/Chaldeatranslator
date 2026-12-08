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
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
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

/** Continuous, user-controlled FGO screen translator. All OCR and inference stay on-device. */
class FloatingTranslatorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ocrBusy = AtomicBoolean(false)
    private val translationBusy = AtomicBoolean(false)
    // Small RAM-only cache: FGO repeats UI labels, battle commands and dialogue fragments.
    private val translationCache = object : LruCache<String, String>(128) {}
    private val captureEnabled = AtomicBoolean(false)
    private val latinRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val japaneseRecognizer by lazy { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) }

    private lateinit var windowManager: WindowManager
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var panel: LinearLayout? = null
    private var resultText: TextView? = null
    private var statusText: TextView? = null
    private var lastFrameAt = 0L
    private var candidateText = ""
    private var candidateCount = 0
    @Volatile private var lastTranslatedText = ""
    @Volatile private var pendingTranslation: String? = null
    @Volatile private var sourceMode = SOURCE_AUTO

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        workerThread = HandlerThread("ChaldeaContinuousCapture").apply { start() }
        worker = Handler(workerThread.looper)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode == 0 || data == null) { stopSelf(); return START_NOT_STICKY }
        startAsForeground()
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            startProjection()
            showOverlay()
            ensureModelReady()
        } catch (_: Exception) { stopSelf() }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("ChaldeaTranslator activo")
            .setContentText("Traducción continua de pantalla · procesamiento local")
            .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun startProjection() {
        val metrics = resources.displayMetrics
        imageReader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 3).also { reader ->
            reader.setOnImageAvailableListener({ source ->
                var image: Image? = null
                try {
                    image = source.acquireLatestImage()
                    if (image != null && captureEnabled.get()) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastFrameAt >= FRAME_INTERVAL_MS && ocrBusy.compareAndSet(false, true)) {
                            lastFrameAt = now
                            runOcr(imageToBitmap(image))
                        }
                    }
                } catch (_: Exception) {
                    // Dropped frames are non-fatal.
                } finally { image?.close() }
            }, worker)
        }
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, worker)
        virtualDisplay = projection?.createVirtualDisplay(
            "ChaldeaContinuousTranslator", metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, worker
        )
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val paddedWidth = image.width + (plane.rowStride - plane.pixelStride * image.width) / plane.pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        padded.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun runOcr(bitmap: Bitmap) {
        val input = InputImage.fromBitmap(bitmap, 0)
        // NA/JP modes invoke only their matching recognizer. AUTO tries Latin first
        // and falls back to Japanese only when Latin returns no useful text or
        // already contains Japanese script. This avoids running both models per frame.
        fun finish(text: Text?) {
            try {
                val recognized = extractScreenText(text).trim()
                if (recognized.isNotBlank()) acceptOcrText(recognized)
                else { candidateText = ""; candidateCount = 0 }
            } catch (_: Exception) {
                // Keep the last valid translation visible.
            } finally {
                bitmap.recycle()
                ocrBusy.set(false)
            }
        }
        when (sourceMode) {
            SOURCE_JP -> japaneseRecognizer.process(input)
                .addOnCompleteListener { task -> finish(if (task.isSuccessful) task.result else null) }
            SOURCE_NA -> latinRecognizer.process(input)
                .addOnCompleteListener { task -> finish(if (task.isSuccessful) task.result else null) }
            else -> latinRecognizer.process(input).addOnCompleteListener { latinTask ->
                val latin = if (latinTask.isSuccessful) latinTask.result else null
                val latinText = latin?.text.orEmpty()
                val needsJapanese = latinText.isBlank() || latinText.any(::isJapaneseCharacter)
                if (needsJapanese) {
                    japaneseRecognizer.process(input).addOnCompleteListener { jpTask ->
                        finish(if (jpTask.isSuccessful) jpTask.result else latin)
                    }
                } else finish(latin)
            }
        }
    }

    private fun isJapaneseCharacter(char: Char): Boolean =
        char in '\u3040'..'\u30ff' || char in '\u4e00'..'\u9fff'

    private fun selectOcrResult(latin: Text?, japanese: Text?): Text? {
        val jp = japanese?.text.orEmpty()
        val containsJapanese = jp.any { it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' }
        return when (sourceMode) {
            SOURCE_JP -> japanese ?: latin
            SOURCE_NA -> latin ?: japanese
            else -> if (containsJapanese) japanese else latin ?: japanese
        }
    }

    private fun extractScreenText(text: Text?): String {
        if (text == null) return ""
        val overlayRect = Rect()
        panel?.getGlobalVisibleRect(overlayRect)
        return text.textBlocks.flatMap { it.lines }.filter { line ->
            val box = line.boundingBox
            box == null || overlayRect.isEmpty || !overlayRect.contains(box.centerX(), box.centerY())
        }.joinToString("\n") { it.text }
    }

    private fun acceptOcrText(text: String) {
        if (text == candidateText) candidateCount++ else { candidateText = text; candidateCount = 1 }
        if (candidateCount >= STABLE_FRAMES && text != lastTranslatedText) {
            pendingTranslation = text
            startPendingTranslation()
        }
    }

    private fun startPendingTranslation() {
        if (!translationBusy.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (true) {
                    val text = pendingTranslation ?: break
                    pendingTranslation = null
                    if (text == lastTranslatedText) continue
                    statusText?.text = "Texto nuevo detectado · traduciendo…"
                    val engine = ChaldeaRuntime.engine
                    val model = java.io.File(filesDir, "models/index-translate-2b.gguf")
                    if (!engine.runtimeInfo().modelLoaded) {
                        check(model.isFile && model.length() > 0L) { "No se encontró el GGUF guardado. Importa el modelo en ChaldeaTranslator." }
                        withContext(Dispatchers.IO) { engine.loadModel(model) }
                    }
                    val glossary = withContext(Dispatchers.IO) { GlossaryLoader.loadBundled(this@FloatingTranslatorService) }
                    val cached = translationCache.get(text)
                    val translated = cached ?: withContext(Dispatchers.IO) {
                        TranslationPipeline(engine, glossary).translate(TranslationInput(text = text, maxTokens = 512)).translation
                    }.also { translationCache.put(text, it) }
                    lastTranslatedText = text
                    resultText?.text = translated
                    statusText?.text = "EN VIVO · OCR continuo · " + when (sourceMode) {
                        SOURCE_JP -> "FGO JP"
                        SOURCE_NA -> "FGO NA"
                        else -> "AUTO"
                    }
                }
            } catch (error: Exception) {
                statusText?.text = "Error de traducción: " + (error.message ?: "desconocido")
            } finally {
                translationBusy.set(false)
                if (pendingTranslation != null) startPendingTranslation()
            }
        }
    }

    private fun showOverlay() {
        if (!android.provider.Settings.canDrawOverlays(this)) { stopSelf(); return }
        val background = GradientDrawable().apply {
            setColor(0xF0182033.toInt()); cornerRadius = 24f; setStroke(2, 0xFF78D8C8.toInt())
        }
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.background = background
        root.setPadding(16, 12, 16, 14)
        val header = TextView(this).apply { text = "CHALDEA · TRADUCCIÓN EN VIVO"; setTextColor(0xFF78D8C8.toInt()); textSize = 12f }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sourceButton = Button(this)
        sourceButton.text = "AUTO"
        sourceButton.setOnClickListener {
            sourceMode = when (sourceMode) { SOURCE_AUTO -> SOURCE_NA; SOURCE_NA -> SOURCE_JP; else -> SOURCE_AUTO }
            sourceButton.setText(when (sourceMode) { SOURCE_NA -> "FGO NA"; SOURCE_JP -> "FGO JP"; else -> "AUTO" })
            candidateText = ""; candidateCount = 0
        }
        val pauseButton = Button(this)
        pauseButton.text = "Pausar"
        pauseButton.setOnClickListener {
            val enabled = !captureEnabled.get()
            captureEnabled.set(enabled)
            pauseButton.setText(if (enabled) "Pausar" else "Reanudar")
            statusText?.text = if (enabled) "EN VIVO · buscando texto…" else "PAUSADO"
        }
        val closeButton = Button(this).apply { text = "×"; setOnClickListener { stopSelf() } }
        controls.addView(sourceButton, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(pauseButton, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(closeButton, LinearLayout.LayoutParams(-2, -2))
        val status = TextView(this).apply { text = "Cargando modelo local…"; setTextColor(0xFF78D8C8.toInt()); textSize = 11f }
        val output = TextView(this).apply {
            text = "La traducción aparecerá aquí cuando detecte un diálogo estable."
            setTextColor(0xFFF3F5FA.toInt()); textSize = 14f; setPadding(0, 8, 0, 4)
        }
        val scroll = ScrollView(this).apply { addView(output) }
        root.addView(header); root.addView(controls); root.addView(status)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 220))
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.90f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (resources.displayMetrics.heightPixels * 0.10f).toInt() }
        panel = root; resultText = output; statusText = status
        windowManager.addView(root, params)
    }

    private fun ensureModelReady() {
        scope.launch {
            try {
                val engine = ChaldeaRuntime.engine
                if (!engine.runtimeInfo().modelLoaded) {
                    val model = java.io.File(filesDir, "models/index-translate-2b.gguf")
                    check(model.isFile && model.length() > 0L) { "Importa primero el GGUF en ChaldeaTranslator." }
                    statusText?.text = "Cargando Index Translate 2B…"
                    withContext(Dispatchers.IO) { engine.loadModel(model) }
                }
                captureEnabled.set(true)
                statusText?.text = "EN VIVO · esperando diálogo · OCR local"
            } catch (error: Exception) { statusText?.text = error.message ?: "No se pudo cargar el modelo." }
        }
    }

    override fun onDestroy() {
        captureEnabled.set(false); ocrBusy.set(false)
        try { panel?.let { windowManager.removeView(it) } } catch (_: Exception) { }
        panel = null; resultText = null; statusText = null
        virtualDisplay?.release(); virtualDisplay = null
        imageReader?.close(); imageReader = null
        projection?.stop(); projection = null
        latinRecognizer.close(); japaneseRecognizer.close()
        workerThread.quitSafely(); scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Traductor flotante", NotificationManager.IMPORTANCE_LOW)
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
        private const val STABLE_FRAMES = 2
        private const val SOURCE_AUTO = 0
        private const val SOURCE_NA = 1
        private const val SOURCE_JP = 2
    }
}
