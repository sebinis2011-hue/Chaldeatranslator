package com.sebinis2011.chaldeatranslator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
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
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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

/**
 * User-controlled floating translator:
 * - MediaProjection captures one frame only when the user taps Translate.
 * - ML Kit OCR and the GGUF inference both run on-device.
 * - No screenshot or recognized text is uploaded.
 */
class FloatingTranslatorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val capturePending = AtomicBoolean(false)
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private lateinit var windowManager: WindowManager
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var panel: LinearLayout? = null
    private var resultText: TextView? = null
    private var captureButton: Button? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        workerThread = HandlerThread("ChaldeaScreenCapture").apply { start() }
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
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("ChaldeaTranslator activo")
            .setContentText("El traductor flotante está listo. Toca Traducir para capturar una pantalla.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startProjection() {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).also { reader ->
            reader.setOnImageAvailableListener({ source ->
                if (capturePending.compareAndSet(true, false)) {
                    var image: Image? = null
                    try {
                        image = source.acquireLatestImage()
                        if (image != null) {
                            val bitmap = imageToBitmap(image)
                            runOcr(bitmap)
                        } else {
                            restoreOverlay("No se pudo obtener el fotograma. Inténtalo otra vez.")
                        }
                    } catch (error: Exception) {
                        restoreOverlay(error.message ?: "Falló la captura de pantalla.")
                    } finally {
                        image?.close()
                    }
                } else {
                    // Drain frames so ImageReader never stalls.
                    source.acquireLatestImage()?.close()
                }
            }, worker)
        }
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, worker)
        virtualDisplay = projection?.createVirtualDisplay(
            "ChaldeaTranslatorCapture",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            worker
        )
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val paddedWidth = image.width + (rowStride - pixelStride * image.width) / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun runOcr(bitmap: Bitmap) {
        resultText?.text = "Reconociendo texto de la pantalla…"
        val input = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(input)
            .addOnSuccessListener { visionText ->
                val recognized = visionText.textBlocks
                    .flatMap { block -> block.lines }
                    .joinToString("\n") { it.text }
                    .trim()
                bitmap.recycle()
                if (recognized.isBlank()) {
                    restoreOverlay("No se detectó texto. Prueba con el diálogo visible y nítido.")
                } else {
                    translateRecognizedText(recognized)
                }
            }
            .addOnFailureListener { error ->
                bitmap.recycle()
                restoreOverlay(error.message ?: "El reconocimiento OCR falló.")
            }
    }

    private fun translateRecognizedText(text: String) {
        scope.launch {
            resultText?.text = "Traduciendo con Index Translate 2B…"
            try {
                val engine = ChaldeaRuntime.engine
                val model = java.io.File(filesDir, "models/index-translate-2b.gguf")
                if (!engine.runtimeInfo().modelLoaded) {
                    check(model.isFile && model.length() > 0L) { "No se encontró el GGUF guardado. Abre ChaldeaTranslator e importa el modelo." }
                    withContext(Dispatchers.IO) { engine.loadModel(model) }
                }
                val glossary = withContext(Dispatchers.IO) { GlossaryLoader.loadBundled(this@FloatingTranslatorService) }
                val output = TranslationPipeline(engine, glossary).translate(
                    TranslationInput(text = text, maxTokens = 768)
                )
                restoreOverlay(output.translation)
            } catch (error: Exception) {
                restoreOverlay(error.message ?: "No se pudo traducir el texto capturado.")
            }
        }
    }

    private fun showOverlay() {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val background = GradientDrawable().apply {
            setColor(0xF0182033.toInt())
            cornerRadius = 28f
            setStroke(2, 0xFF78D8C8.toInt())
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = background
            setPadding(18, 14, 18, 16)
        }
        val header = TextView(this).apply {
            text = "CHALDEA · TRADUCTOR FLOTANTE"
            setTextColor(0xFF78D8C8.toInt())
            textSize = 13f
            setPadding(0, 0, 0, 10)
        }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val capture = Button(this).apply {
            text = "Traducir pantalla"
            isEnabled = false
            setOnClickListener { captureCurrentScreen() }
        }
        val close = Button(this).apply {
            text = "×"
            setOnClickListener { stopSelf() }
        }
        controls.addView(capture, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(close, LinearLayout.LayoutParams(-2, -2))
        val output = TextView(this).apply {
            text = "Abre FGO y toca «Traducir pantalla» para traducir el diálogo visible."
            setTextColor(0xFFF3F5FA.toInt())
            textSize = 14f
            setPadding(0, 12, 0, 4)
        }
        val scroll = ScrollView(this).apply {
            addView(output)
        }
        root.addView(header)
        root.addView(controls)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 300))
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.88f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (resources.displayMetrics.heightPixels * 0.12f).toInt()
        }
        panel = root
        resultText = output
        captureButton = capture
        windowManager.addView(root, params)
    }

    private fun captureCurrentScreen() {
        if (capturePending.get()) return
        captureButton?.isEnabled = false
        resultText?.text = "Capturando pantalla…"
        panel?.visibility = android.view.View.INVISIBLE
        // Hide the overlay before capturing so its controls are not sent to OCR.
        worker.postDelayed({
            capturePending.set(true)
        }, 250)
    }

    private fun restoreOverlay(message: String) {
        scope.launch(Dispatchers.Main) {
            panel?.visibility = android.view.View.VISIBLE
            captureButton?.isEnabled = true
            resultText?.text = message
        }
    }

    private fun ensureModelReady() {
        scope.launch {
            try {
                val engine = ChaldeaRuntime.engine
                if (!engine.runtimeInfo().modelLoaded) {
                    val model = java.io.File(filesDir, "models/index-translate-2b.gguf")
                    if (model.isFile && model.length() > 0L) {
                        resultText?.text = "Cargando modelo local…"
                        withContext(Dispatchers.IO) { engine.loadModel(model) }
                        captureButton?.isEnabled = true
                        resultText?.text = "Modelo listo. Abre FGO y toca Traducir pantalla."
                    } else {
                        resultText?.text = "Importa primero el modelo GGUF en ChaldeaTranslator."
                    }
                } else {
                    captureButton?.isEnabled = true
                    resultText?.text = "Modelo listo. Abre FGO y toca Traducir pantalla."
                }
            } catch (error: Exception) {
                resultText?.text = error.message ?: "No se pudo cargar el modelo."
            }
        }
    }

    override fun onDestroy() {
        capturePending.set(false)
        try {
            panel?.let { windowManager.removeView(it) }
        } catch (_: Exception) { }
        panel = null
        resultText = null
        captureButton = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        projection?.stop()
        projection = null
        recognizer.close()
        workerThread.quitSafely()
        scope.cancel()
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
    }
}
