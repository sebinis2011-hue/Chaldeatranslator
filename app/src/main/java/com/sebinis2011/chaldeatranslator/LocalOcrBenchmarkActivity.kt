package com.sebinis2011.chaldeatranslator

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class BenchmarkSample(
    val file: File,
    val sha256: String,
    val width: Int,
    val height: Int,
    val reference: String = "",
    val hypothesis: String = "",
    val latencyMs: Long? = null,
    val error: String? = null,
    val meikiHypothesis: String = "",
    val meikiLatencyMs: Long? = null,
    val meikiError: String? = null,
)

class LocalOcrBenchmarkActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LocalOcrBenchmarkScreen() }
    }
}

@Composable
private fun LocalOcrBenchmarkScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var samples by remember { mutableStateOf(emptyList<BenchmarkSample>()) }
    var status by remember { mutableStateOf("Las capturas y el informe permanecen en este teléfono.") }
    var busy by remember { mutableStateOf(false) }
    var meikiStatus by remember { mutableStateOf("Meiki MNN todavía no se ha inspeccionado en este dispositivo.") }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true
            status = "Copiando capturas al espacio privado…"
            try {
                val imported = withContext(Dispatchers.IO) {
                    val dir = File(context.filesDir, "benchmark/fgo-v1/images").apply { mkdirs() }
                    uris.mapIndexedNotNull { index, uri ->
                        runCatching {
                            val bitmap = decodeBitmap(context, uri)
                            val file = File(dir, "fgo-${System.currentTimeMillis()}-${index}.png")
                            file.outputStream().use { out ->
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "No se pudo guardar la imagen." }
                            }
                            val sample = BenchmarkSample(
                                file = file,
                                sha256 = sha256(file),
                                width = bitmap.width,
                                height = bitmap.height
                            )
                            bitmap.recycle()
                            sample
                        }.getOrNull()
                    }
                }
                samples = samples + imported
                status = "${imported.size} capturas importadas. No se han enviado a ningún servidor."
            } catch (error: Exception) {
                status = error.message ?: "No se pudieron importar las capturas."
            } finally { busy = false }
        }
    }

    val meikiExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(buildMeikiDiagnosticReport(meikiStatus))
                    } ?: error("Android no pudo crear el diagnóstico Meiki.")
                }
            }.onSuccess { status = "Diagnóstico completo de Meiki exportado." }
             .onFailure { status = it.message ?: "Falló la exportación del diagnóstico Meiki." }
        }
    }

    val reportExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(buildBenchmarkReport(samples))
                    } ?: error("Android no pudo crear el informe.")
                }
            }.onSuccess { status = "Informe exportado. Puedes compartir solo ese archivo de texto." }
             .onFailure { status = it.message ?: "Falló la exportación." }
        }
    }

    MaterialTheme {
        Scaffold { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Benchmark local de FGO", style = MaterialTheme.typography.headlineSmall)
                Text("Compara PaddleOCR y Meiki MNN experimental sobre las mismas capturas locales. Meiki usa CPU y solo reconoce líneas horizontales; todavía necesita validación en este dispositivo.")
                Text(status, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { imagePicker.launch(arrayOf("image/png", "image/jpeg", "image/webp")) }, enabled = !busy) {
                        Text("Añadir capturas")
                    }
                    Button(onClick = {
                        scope.launch {
                            if (samples.isEmpty()) { status = "Primero añade capturas."; return@launch }
                            busy = true
                            status = "Preparando PaddleOCR. La primera descarga requiere conexión…"
                            var engine: dev.chaldea.ocr.OcrEngine? = null
                            try {
                                engine = PaddleOcrModelManager.createEngine(context)
                                val results = withContext(Dispatchers.IO) {
                                    samples.map { sample ->
                                        runCatching {
                                            val bitmap = BitmapFactoryCompat.decode(sample.file)
                                            val result = try {
                                                engine!!.recognize(OcrInput(bitmap), OcrOptions(languageTags = listOf("ja")))
                                            } finally { bitmap.recycle() }
                                            sample.copy(
                                                hypothesis = result.regions.joinToString("\n") { it.text },
                                                latencyMs = result.processingTimeMillis
                                            )
                                        }.getOrElse { sample.copy(error = it.message ?: "OCR failed") }
                                    }
                                }
                                samples = results
                                status = "PaddleOCR terminó: ${results.size} capturas procesadas. Añade las transcripciones de referencia y exporta el informe."
                            } catch (error: Exception) {
                                status = error.message ?: "No se pudo ejecutar PaddleOCR."
                            } finally {
                                runCatching { engine?.close() }
                                busy = false
                            }
                        }
                    }, enabled = !busy && samples.isNotEmpty()) { Text("Ejecutar PaddleOCR") }
                }
                Button(
                    onClick = {
                        scope.launch {
                            if (samples.isEmpty()) { status = "Primero añade capturas."; return@launch }
                            busy = true
                            status = "Ejecutando Meiki MNN en CPU. Primera ejecución puede descargar los modelos…"
                            try {
                                val results = samples.map { sample ->
                                    runCatching {
                                        val bitmap = withContext(Dispatchers.IO) { BitmapFactoryCompat.decode(sample.file) }
                                        try {
                                            val result = MeikiMnnOcrEngine.recognize(context, bitmap)
                                            sample.copy(
                                                meikiHypothesis = result.lines.joinToString("\n") { it.text },
                                                meikiLatencyMs = result.latencyMs,
                                                meikiError = if (result.verticalUnsupported > 0) {
                                                    "Líneas verticales detectadas sin lector vertical: \${result.verticalUnsupported}"
                                                } else null
                                            )
                                        } finally { bitmap.recycle() }
                                    }.getOrElse { sample.copy(meikiError = it.message ?: "Meiki inference failed") }
                                }
                                samples = results
                                status = "Meiki MNN terminó en \${results.size} capturas. Revisa resultados y latencias antes de cualquier comparación."
                            } catch (error: Exception) {
                                status = error.message ?: "No se pudo ejecutar Meiki MNN."
                            } finally { busy = false }
                        }
                    },
                    enabled = !busy && samples.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Ejecutar Meiki MNN (experimental)") }
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            meikiStatus = "Descargando modelos MNN verificados y creando sesiones CPU…"
                            try {
                                meikiStatus = MeikiMnnRuntime.inspectPinnedModels(context)
                            } catch (error: Exception) {
                                meikiStatus = error.message ?: "Falló la inspección de modelos Meiki MNN."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Comprobar runtime y modelos Meiki MNN") }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Diagnóstico completo de Meiki", style = MaterialTheme.typography.titleSmall)
                        Text(
                            meikiStatus,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(meikiStatus))
                                    status = "Resultado completo de Meiki copiado."
                                },
                                enabled = meikiStatus.contains("\"runtime\"")
                            ) { Text("Copiar resultado") }
                            OutlinedButton(
                                onClick = { meikiExporter.launch("meiki-mnn-diagnostic.txt") },
                                enabled = meikiStatus.contains("\"runtime\"")
                            ) { Text("Exportar .txt") }
                        }
                    }
                }
                Button(onClick = { reportExporter.launch("fgo-ocr-benchmark.md") }, enabled = !busy && samples.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text("Exportar informe de texto")
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(samples) { index, sample ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Muestra ${index + 1} · ${sample.width}×${sample.height}")
                                Text("SHA-256: ${sample.sha256.take(16)}…", style = MaterialTheme.typography.labelSmall)
                                OutlinedTextField(
                                    value = sample.reference,
                                    onValueChange = { value -> samples = samples.toMutableList().also { it[index] = sample.copy(reference = value) } },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Texto japonés correcto (opcional por ahora)") },
                                    minLines = 1
                                )
                                if (sample.hypothesis.isNotBlank()) Text("PaddleOCR: ${sample.hypothesis}")
                                sample.latencyMs?.let { Text("PaddleOCR: ${it} ms") }
                                if (sample.meikiHypothesis.isNotBlank()) Text("Meiki MNN: ${sample.meikiHypothesis}")
                                sample.meikiLatencyMs?.let { Text("Meiki MNN: ${it} ms") }
                                sample.meikiError?.let { Text("Meiki: $it") }
                                sample.error?.let { Text("PaddleOCR error: $it") }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun decodeBitmap(context: android.content.Context, uri: Uri): Bitmap {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    return ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = false
    }
}

private object BitmapFactoryCompat {
    fun decode(file: File): Bitmap {
        val source = ImageDecoder.createSource(file)
        return ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }
    }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun buildBenchmarkReport(samples: List<BenchmarkSample>): String = buildString {
    appendLine("# FGO OCR benchmark")
    appendLine("- Date: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
    appendLine("- Device: ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.RELEASE}")
    appendLine("- Baseline: PaddleOCR PP-OCRv6-small")
    appendLine("- Candidate: Meiki MNN 3.6.2 experimental horizontal OCR inference; vertical reader unavailable in the pinned model package.")
    appendLine("- Meiki status: inference output is experimental and requires review against the pinned reference set.")
    appendLine("- Captures remain local; this report contains OCR text and metadata only.")
    appendLine()
    samples.forEachIndexed { index, sample ->
        appendLine("## Sample ${index + 1}")
        appendLine("- Image: ${sample.file.name}")
        appendLine("- SHA-256: ${sample.sha256}")
        appendLine("- Dimensions: ${sample.width}x${sample.height}")
        appendLine("- Latency: ${sample.latencyMs?.let { "$it ms" } ?: "not run"}")
        appendLine("- Reference: ${sample.reference.ifBlank { "(not entered)"} }")
        appendLine("- PaddleOCR: ${sample.hypothesis.ifBlank { "(not run)"} }")
        appendLine("- Meiki MNN: ${sample.meikiHypothesis.ifBlank { "(not run)"} }")
        appendLine("- Meiki latency: ${sample.meikiLatencyMs?.let { "$it ms" } ?: "not run"}")
        sample.meikiError?.let { appendLine("- Meiki note/error: $it") }
        val referenceForCer = sample.reference.replace("\n", "").replace("\r", "")
        if (referenceForCer.isNotBlank() && sample.hypothesis.isNotBlank()) {
            val hypothesisForCer = sample.hypothesis.replace("\n", "").replace("\r", "")
            val distance = levenshtein(referenceForCer, hypothesisForCer)
            val cer = distance.toDouble() / referenceForCer.length.coerceAtLeast(1)
            appendLine("- PaddleOCR CER (line breaks excluded): ${"%.4f".format(Locale.US, cer)}")
            appendLine("- PaddleOCR exact output: ${sample.reference == sample.hypothesis}")
        }
        if (referenceForCer.isNotBlank() && sample.meikiHypothesis.isNotBlank()) {
            val hypothesisForCer = sample.meikiHypothesis.replace("\n", "").replace("\r", "")
            val distance = levenshtein(referenceForCer, hypothesisForCer)
            val cer = distance.toDouble() / referenceForCer.length.coerceAtLeast(1)
            appendLine("- Meiki MNN CER (line breaks excluded): ${"%.4f".format(Locale.US, cer)}")
            appendLine("- Meiki MNN exact output: ${sample.reference == sample.meikiHypothesis}")
        }
        sample.error?.let { appendLine("- Error: $it") }
        appendLine()
    }
}


private fun buildMeikiDiagnosticReport(raw: String): String = buildString {
    appendLine("# Meiki MNN device diagnostic")
    appendLine("- Date: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
    appendLine("- Device: ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.RELEASE}")
    appendLine("- App build: ${android.os.Build.DISPLAY}")
    appendLine("- Scope: model loading and tensor inspection only; this is not an OCR inference result.")
    appendLine()
    appendLine(raw)
}

private fun levenshtein(reference: String, hypothesis: String): Int {
    var previous = IntArray(hypothesis.length + 1) { it }
    reference.forEachIndexed { index, char ->
        val current = IntArray(hypothesis.length + 1)
        current[0] = index + 1
        hypothesis.forEachIndexed { j, other ->
            current[j + 1] = minOf(
                current[j] + 1,
                previous[j + 1] + 1,
                previous[j] + if (char == other) 0 else 1
            )
        }
        previous = current
    }
    return previous[hypothesis.length]
}
