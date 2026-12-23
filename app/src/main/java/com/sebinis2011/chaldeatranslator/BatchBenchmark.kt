package com.sebinis2011.chaldeatranslator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.fusion.FusionOcrEngine
import com.sebinis2011.chaldeatranslator.ocr.DialogueBlockAssembler
import com.sebinis2011.chaldeatranslator.translation.GlossaryLoader
import com.sebinis2011.chaldeatranslator.translation.TranslationInput
import com.sebinis2011.chaldeatranslator.translation.TranslationPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Result of running OCR + translation over a single screenshot. */
data class BenchmarkImageResult(
    val name: String,
    val ocrMillis: Long,
    val translateMillis: Long,
    val regionCount: Int,
    val blockCount: Int,
    val sourceText: String,
    val translatedText: String,
    val error: String? = null,
)

/** Aggregate of a full batch run, with a plain-text report for sharing. */
data class BenchmarkReport(
    val engineId: String,
    val modelName: String,
    val results: List<BenchmarkImageResult>,
) {
    val okCount: Int get() = results.count { it.error == null }
    val errorCount: Int get() = results.count { it.error != null }
    val totalMillis: Long get() = results.sumOf { it.ocrMillis + it.translateMillis }
    val ocrTotalMillis: Long get() = results.sumOf { it.ocrMillis }
    val translateTotalMillis: Long get() = results.sumOf { it.translateMillis }

    private fun averageMillis(pick: (BenchmarkImageResult) -> Long): Long =
        if (results.isEmpty()) 0L else results.sumOf(pick) / results.size

    val ocrAverageMillis: Long get() = averageMillis { it.ocrMillis }
    val translateAverageMillis: Long get() = averageMillis { it.translateMillis }
    val perImageAverageMillis: Long get() = averageMillis { it.ocrMillis + it.translateMillis }

    val imagesPerMinute: Long
        get() = if (totalMillis <= 0L) 0L else results.size * 60_000L / totalMillis

    fun toText(): String = buildString {
        appendLine("CHALDEA · PRUEBA POR LOTES")
        appendLine("Motor OCR: $engineId")
        appendLine("Modelo: $modelName")
        appendLine("Imágenes: ${results.size} · OK $okCount · Con error $errorCount")
        appendLine("Tiempo total: ${formatMillis(totalMillis)}")
        appendLine(
            "OCR: total ${formatMillis(ocrTotalMillis)} · media ${ocrAverageMillis} ms/imagen"
        )
        appendLine(
            "Traducción: total ${formatMillis(translateTotalMillis)} · media ${translateAverageMillis} ms/imagen"
        )
        appendLine("Media por imagen: ${perImageAverageMillis} ms · ${imagesPerMinute} img/min")
        appendLine("—")
        results.forEachIndexed { index, result ->
            appendLine("#${index + 1} ${result.name}")
            if (result.error != null) {
                appendLine("   ERROR: ${result.error}")
            } else {
                appendLine(
                    "   OCR ${result.ocrMillis} ms · ${result.regionCount} regiones · " +
                        "${result.blockCount} bloques · Trad ${result.translateMillis} ms"
                )
                appendLine("   JP: ${result.sourceText.replace('\n', ' ')}")
                appendLine("   ES: ${result.translatedText.replace('\n', ' ')}")
            }
        }
    }
}

/**
 * Runs the real capture path (ROI crop → OCR → dialogue assembly → translation)
 * over a sequence of images, exactly like the floating service does per frame,
 * so sustained recognition/translation speed can be measured on the device.
 *
 * The neural engine and the OCR runtime are Android-only, so this must run on
 * the device; it never runs in the JVM unit tests.
 */
object BatchBenchmark {
    private const val MAX_DIMENSION = 2560

    suspend fun run(
        context: Context,
        uris: List<Uri>,
        modelName: String,
        onProgress: (done: Int, total: Int, current: String) -> Unit,
    ): BenchmarkReport {
        val selectedEngine = context
            .getSharedPreferences(FloatingTranslatorService.OCR_ENGINE_PREFS, Context.MODE_PRIVATE)
            .getString(FloatingTranslatorService.PREF_OCR_ENGINE, FloatingTranslatorService.OCR_ENGINE_FUSION)
            ?: FloatingTranslatorService.OCR_ENGINE_FUSION
        val roiTopRatio = context
            .getSharedPreferences(FloatingTranslatorService.DIAGNOSTICS_PREFS, Context.MODE_PRIVATE)
            .getFloat(FloatingTranslatorService.PREF_ROI_TOP_RATIO, FloatingTranslatorService.DEFAULT_ROI_TOP_RATIO)
            .coerceIn(0f, 0.8f)
        // La captura real corrige el OCR antes de traducir cuando el ajuste está
        // activo; la prueba debe hacer lo mismo para reflejar la ruta de verdad.
        val correctOcr = ChaldeaPrefs.correctOcr(context)

        val ocr = createOcrEngine(context, selectedEngine)
        try {
            val glossary = withContext(Dispatchers.IO) { GlossaryLoader.loadBundled(context) }
            val pipeline = TranslationPipeline(ChaldeaRuntime.engine, glossary)
            val results = ArrayList<BenchmarkImageResult>(uris.size)
            uris.forEachIndexed { index, uri ->
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "imagen ${index + 1}"
                onProgress(index, uris.size, name)
                results += runOne(context, ocr, pipeline, uri, name, roiTopRatio, correctOcr)
            }
            onProgress(uris.size, uris.size, "")
            return BenchmarkReport(ocr.engineId, modelName, results)
        } finally {
            runCatching { ocr.close() }
        }
    }

    private suspend fun runOne(
        context: Context,
        ocr: OcrEngine,
        pipeline: TranslationPipeline,
        uri: Uri,
        name: String,
        roiTopRatio: Float,
        correctOcr: Boolean,
    ): BenchmarkImageResult {
        return try {
            val decoded = withContext(Dispatchers.IO) { decode(context, uri) }
                ?: return BenchmarkImageResult(
                    name, 0L, 0L, 0, 0, "", "", error = "No se pudo abrir la imagen."
                )

            // Same crop the floating service applies to every captured frame.
            val roiLeft = decoded.width / 10
            val roiTop = (decoded.height * roiTopRatio).toInt().coerceIn(0, decoded.height - 1)
            val roiWidth = (decoded.width - roiLeft * 2).coerceAtLeast(1)
            val roiHeight = (decoded.height - roiTop).coerceAtLeast(1)
            val roi = Bitmap.createBitmap(decoded, roiLeft, roiTop, roiWidth, roiHeight)
            if (roi !== decoded) decoded.recycle()

            val ocrStarted = SystemClock.elapsedRealtime()
            val recognized = withContext(Dispatchers.Default) {
                ocr.recognize(OcrInput(roi), OcrOptions(languageTags = listOf("ja")))
            }
            val ocrMillis = SystemClock.elapsedRealtime() - ocrStarted
            roi.recycle()

            val blocks = DialogueBlockAssembler.assemble(recognized.regions, roiWidth, roiHeight)
            // La captura real limpia cada bloque con el corrector antes de
            // traducir cuando el ajuste está activo; replicarlo aquí mantiene la
            // prueba alineada con lo que hace la app (si no, el ruido OCR como
            // 14A/Tt sobrevive en el informe aunque la captura lo corrija).
            val sourceTexts = blocks.map { block ->
                val text = block.region.text.trim()
                if (correctOcr && text.isNotEmpty()) {
                    runCatching {
                        withContext(Dispatchers.Default) { pipeline.correctOcr(text) }
                    }.getOrDefault(text)
                } else {
                    text
                }
            }
            val translateStarted = SystemClock.elapsedRealtime()
            val translations = sourceTexts.mapNotNull { text ->
                if (text.isEmpty()) null
                else runCatching { pipeline.translate(TranslationInput(text = text)).translation.trim() }
                    .getOrNull()
            }
            val translateMillis = SystemClock.elapsedRealtime() - translateStarted

            BenchmarkImageResult(
                name = name,
                ocrMillis = ocrMillis,
                translateMillis = translateMillis,
                regionCount = recognized.regions.size,
                blockCount = blocks.size,
                sourceText = sourceTexts.joinToString("\n"),
                translatedText = translations.joinToString("\n"),
            )
        } catch (error: Throwable) {
            BenchmarkImageResult(
                name, 0L, 0L, 0, 0, "", "",
                error = error.message ?: error.javaClass.simpleName,
            )
        }
    }

    private suspend fun createOcrEngine(context: Context, selection: String): OcrEngine {
        if (selection == FloatingTranslatorService.OCR_ENGINE_PADDLE) {
            return PaddleOcrModelManager.createEngine(context)
        }
        // Mirrors FloatingTranslatorService.createOcrEngine: fused MeikiOCR-first
        // engine, degrading to PaddleOCR-only when MeikiOCR cannot be prepared.
        return try {
            val meiki = MeikiOcrModelManager.createEngine(context)
            try {
                FusionOcrEngine(meiki, PaddleOcrModelManager.createEngine(context))
            } catch (error: Throwable) {
                meiki.close()
                throw error
            }
        } catch (error: Exception) {
            PaddleOcrModelManager.createEngine(context)
        }
    }

    private fun decode(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        var sampleSize = 1
        val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
        while (longestSide / sampleSize > MAX_DIMENSION) sampleSize *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }
}

private fun formatMillis(millis: Long): String =
    if (millis >= 60_000L) "${millis / 60_000L} min ${(millis % 60_000L) / 1000}s" else "${millis} ms"
