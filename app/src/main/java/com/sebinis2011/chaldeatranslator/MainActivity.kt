package com.sebinis2011.chaldeatranslator

import android.os.Bundle
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.provider.Settings
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine
import com.sebinis2011.chaldeatranslator.inference.GgufHeaderValidator
import com.sebinis2011.chaldeatranslator.translation.ContentProfile
import com.sebinis2011.chaldeatranslator.translation.GlossaryLoader
import com.sebinis2011.chaldeatranslator.translation.TranslationInput
import com.sebinis2011.chaldeatranslator.translation.TranslationPipeline
import com.sebinis2011.chaldeatranslator.diagnostics.DiagnosticLog
import com.sebinis2011.chaldeatranslator.diagnostics.ShizukuDiagnosticsClient
import java.io.File
import java.nio.file.Files
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ChaldeaNavy = Color(0xFF0B1020)
private val ChaldeaPanel = Color(0xFF151E32)
private val ChaldeaPanelRaised = Color(0xFF1C2942)
private val ChaldeaGold = Color(0xFFE6BC70)
private val ChaldeaMint = Color(0xFF78D8C8)
private val ChaldeaMuted = Color(0xFF9AAAC2)
private val ChaldeaLine = Color(0xFF2A3A55)

private val ChaldeaColors: ColorScheme = darkColorScheme(
    primary = ChaldeaGold,
    onPrimary = ChaldeaNavy,
    secondary = ChaldeaMint,
    onSecondary = ChaldeaNavy,
    background = ChaldeaNavy,
    onBackground = Color(0xFFF3F5FA),
    surface = ChaldeaPanel,
    onSurface = Color(0xFFF3F5FA),
    surfaceVariant = ChaldeaPanelRaised,
    onSurfaceVariant = ChaldeaMuted,
    outline = ChaldeaLine
)

private enum class AppSection(val label: String, val glyph: String) {
    TRANSLATE("Traducir", "T"),
    LIBRARY("Biblioteca", "B"),
    SETTINGS("Ajustes", "A")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ChaldeaApp() }
    }
}

@Composable
private fun ChaldeaApp() {
    var section by remember { mutableStateOf(AppSection.TRANSLATE) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { ChaldeaRuntime.engine }
    var modelFile by remember { mutableStateOf<File?>(null) }
    var modelStatus by remember { mutableStateOf("Buscando el modelo guardado…") }
    var modelLoaded by remember { mutableStateOf(false) }

    // The imported GGUF lives in app-private storage. Restore it after process death.
    LaunchedEffect(Unit) {
        val savedModel = File(context.filesDir, "models/index-translate-2b.gguf")
        if (savedModel.isFile && savedModel.length() > 0L) {
            modelStatus = "Modelo guardado encontrado · cargando…"
            try {
                withContext(Dispatchers.IO) { engine.loadModel(savedModel) }
                modelFile = savedModel
                modelLoaded = true
                modelStatus = "Modelo guardado · cargado automáticamente."
            } catch (error: Exception) {
                modelLoaded = false
                modelStatus = error.message ?: "El modelo guardado no se pudo cargar."
            }
        } else {
            modelStatus = "Selecciona el archivo GGUF de Index Translate 2B."
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                modelStatus = "Copiando el modelo al almacenamiento privado…"
                try {
                    val imported = withContext(Dispatchers.IO) {
                        val directory = File(context.filesDir, "models").apply { mkdirs() }
                        val destination = File(directory, "index-translate-2b.gguf")
                        val temporary = File(directory, "index-translate-2b.gguf.importing")
                        try {
                            val copiedBytes = context.contentResolver.openInputStream(uri)?.use { input ->
                                temporary.outputStream().use { output -> input.copyTo(output) }
                            } ?: error("Android no pudo abrir el archivo seleccionado.")
                            require(copiedBytes >= 8L && temporary.length() >= 8L) {
                                "El archivo GGUF está vacío o incompleto."
                            }
                            GgufHeaderValidator.validate(temporary)
                            // Replace the stored model only after the new file has been copied
                            // and its GGUF header checked. Keep the operation on the same volume.
                            try {
                                Files.move(
                                    temporary.toPath(),
                                    destination.toPath(),
                                    StandardCopyOption.ATOMIC_MOVE,
                                    StandardCopyOption.REPLACE_EXISTING
                                )
                            } catch (_: AtomicMoveNotSupportedException) {
                                Files.move(
                                    temporary.toPath(),
                                    destination.toPath(),
                                    StandardCopyOption.REPLACE_EXISTING
                                )
                            }
                        } finally {
                            if (temporary.exists()) temporary.delete()
                        }
                        destination
                    }
                    modelStatus = "Cargando GGUF. En modelos grandes puede tardar varios minutos…"
                    withContext(Dispatchers.IO) { engine.loadModel(imported) }
                    modelFile = imported
                    modelLoaded = true
                    context.getSharedPreferences("chaldea_model", android.content.Context.MODE_PRIVATE)
                        .edit().putString("model_path", imported.absolutePath).apply()
                    modelStatus = "Modelo guardado · se cargará automáticamente al abrir la aplicación."
                } catch (error: Exception) {
                    modelLoaded = false
                    modelStatus = error.message ?: "No se pudo cargar el modelo."
                }
            }
        }
    }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(context, FloatingTranslatorService::class.java).apply {
                putExtra(FloatingTranslatorService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(FloatingTranslatorService.EXTRA_RESULT_DATA, data)
            }
            context.startForegroundService(serviceIntent)
        }
    }

    val startFloatingTranslator = {
        if (!Settings.canDrawOverlays(context)) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            context.startActivity(settingsIntent)
        } else {
            val manager = context.getSystemService(MediaProjectionManager::class.java)
            screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
        }
    }

    MaterialTheme(colorScheme = ChaldeaColors) {
        Scaffold(
            containerColor = ChaldeaNavy,
            bottomBar = {
                NavigationBar(containerColor = ChaldeaPanel) {
                    AppSection.entries.forEach { item ->
                        NavigationBarItem(
                            selected = section == item,
                            onClick = { section = item },
                            icon = { Text(item.glyph, fontWeight = FontWeight.Bold) },
                            label = { Text(item.label) }
                        )
                    }
                }
            }
        ) { padding ->
            when (section) {
                AppSection.TRANSLATE -> TranslationDashboard(
                    modifier = Modifier.padding(padding),
                    engine = engine,
                    modelLoaded = modelLoaded,
                    modelStatus = modelStatus,
                    onChooseModel = {
                        modelPicker.launch(arrayOf("*/*"))
                    },
                    onStartFloatingTranslator = { startFloatingTranslator() }
                )
                AppSection.LIBRARY -> LibraryScreen(
                    modifier = Modifier.padding(padding)
                )
                AppSection.SETTINGS -> SettingsScreen(
                    modifier = Modifier.padding(padding)
                )
            }
        }
    }
}

@Composable
private fun TranslationDashboard(
    modifier: Modifier = Modifier,
    engine: LlamaCppEngine,
    modelLoaded: Boolean,
    modelStatus: String,
    onChooseModel: () -> Unit,
    onStartFloatingTranslator: () -> Unit
) {
    var sourceText by remember { mutableStateOf("") }
    var selectedProfile by remember { mutableStateOf(ContentProfile.DIALOGUE) }
    var status by remember { mutableStateOf("Importa un GGUF compatible para comenzar.") }
    var translation by remember { mutableStateOf("") }
    var review by remember { mutableStateOf(false) }
    var reviewFeedback by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        HeaderBlock()
        RuntimeCard(
            status = if (modelLoaded) "MODELO LISTO" else "SIN MODELO",
            detail = modelStatus
        )
        Button(
            onClick = onStartFloatingTranslator,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ChaldeaMint,
                contentColor = ChaldeaNavy
            )
        ) {
            Text("Activar traductor flotante de pantalla", fontWeight = FontWeight.Bold)
        }
        Button(
            onClick = onChooseModel,
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && !modelLoaded,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ChaldeaPanelRaised,
                contentColor = ChaldeaGold
            )
        ) {
            Text(if (modelLoaded) "Modelo cargado" else "Importar modelo GGUF")
        }
        SectionHeading("Nueva traducción", "FGO · Novelas visuales · Texto narrativo")
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LanguagePill("EN", "Origen")
                    Text("→", color = ChaldeaGold, modifier = Modifier.padding(top = 8.dp))
                    LanguagePill("ES-419", "Destino")
                }
                Text("Texto original", style = MaterialTheme.typography.titleSmall, color = ChaldeaMuted)
                OutlinedTextField(
                    value = sourceText,
                    onValueChange = { sourceText = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Pega aquí el diálogo o fragmento de FGO…") },
                    minLines = 5,
                    maxLines = 9,
                    shape = RoundedCornerShape(14.dp)
                )
                Text("Perfil narrativo", style = MaterialTheme.typography.titleSmall, color = ChaldeaMuted)
                ProfileRow(
                    profiles = listOf(ContentProfile.DIALOGUE, ContentProfile.NARRATION),
                    selected = selectedProfile,
                    onSelect = { selectedProfile = it }
                )
                ProfileRow(
                    profiles = listOf(ContentProfile.THOUGHT, ContentProfile.ABILITY),
                    selected = selectedProfile,
                    onSelect = { selectedProfile = it }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Revisión auxiliar", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Usa el mismo modelo para revisar coherencia y términos.",
                            color = ChaldeaMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(checked = review, onCheckedChange = { review = it }, enabled = !busy)
                }
                Button(
                    onClick = {
                        if (!modelLoaded) {
                            status = "Primero importa y carga el modelo GGUF."
                        } else if (sourceText.isBlank()) {
                            status = "Añade un texto para traducir."
                        } else {
                            scope.launch {
                                busy = true
                                status = if (review) "Traduciendo y preparando revisión auxiliar…" else "Traduciendo localmente…"
                                translation = ""
                                reviewFeedback = ""
                                try {
                                    val glossary = withContext(Dispatchers.IO) {
                                        GlossaryLoader.loadBundled(context)
                                    }
                                    DiagnosticLog.record(context, "MANUAL_TRANSLATION_START", "Iniciando traducción manual.", details = "caracteres_entrada=" + sourceText.length + "; perfil=" + selectedProfile.name)
                                    val result = TranslationPipeline(engine, glossary).translate(
                                        TranslationInput(
                                            text = sourceText,
                                            profile = selectedProfile,
                                            requestReview = review,
                                            maxTokens = 768
                                        )
                                    )
                                    translation = result.translation
                                    DiagnosticLog.record(context, "MANUAL_TRANSLATION_DONE", "Traducción manual completada.", details = "caracteres_salida=" + result.translation.length + "; validacion=" + result.validation.valid)
                                    reviewFeedback = result.review?.let { if (it.completed) it.feedback else (it.error ?: "La revisión no pudo completarse.") }.orEmpty()
                                    status = if (result.validation.valid) {
                                        "Traducción completada · Validación terminológica correcta."
                                    } else {
                                        "Traducción completada con alertas terminológicas."
                                    }
                                } catch (error: Exception) {
                                    DiagnosticLog.record(context, "MANUAL_TRANSLATION_ERROR", "Falló la traducción manual.", level = "ERROR", details = error.javaClass.name + ": " + (error.message ?: "sin detalle"))
                                    status = error.message ?: "La traducción falló."
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChaldeaGold,
                        contentColor = ChaldeaNavy
                    )
                ) {
                    Text(if (busy) "Procesando…" else "Traducir texto", fontWeight = FontWeight.Bold)
                }
                Text(status, color = ChaldeaMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        SectionHeading("Resultado", "Traducción generada localmente")
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("ESPAÑOL LATINO", color = ChaldeaMint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text(
                    translation.ifBlank { "La traducción aparecerá aquí después de ejecutar el modelo." },
                    color = if (translation.isBlank()) ChaldeaMuted else Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
                if (reviewFeedback.isNotBlank()) {
                    Spacer(Modifier.height(16.dp))
                    Text("REVISIÓN AUXILIAR", color = ChaldeaGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(reviewFeedback, color = ChaldeaMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text(
            "CHALDEA TRANSLATION SYSTEM  /  LOCAL INFERENCE",
            color = ChaldeaMuted,
            fontSize = 9.sp,
            letterSpacing = 1.2.sp,
            modifier = Modifier.padding(vertical = 8.dp)
        )
    }
}

@Composable
private fun HeaderBlock() {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("CHALDEA", color = ChaldeaGold, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            Text("TRANSLATION DIVISION", color = ChaldeaMuted, fontSize = 10.sp, letterSpacing = 1.sp)
        }
        Text(
            "Traductor de campo",
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text("Traducción literaria privada, directamente en tu dispositivo.", color = ChaldeaMuted)
    }
}

@Composable
private fun RuntimeCard(status: String, detail: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ChaldeaPanelRaised),
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(15.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                Text("MOTOR DE TRADUCCIÓN", color = ChaldeaMuted, fontSize = 10.sp, letterSpacing = 1.sp)
                Text("Index Translate 2B", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Modelo GGUF · llama.cpp", color = ChaldeaMuted, fontSize = 12.sp)
                Text(detail, color = ChaldeaMuted, fontSize = 10.sp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("ESTADO", color = ChaldeaMuted, fontSize = 10.sp, letterSpacing = 1.sp)
                Text(status, color = ChaldeaGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(subtitle, color = ChaldeaMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LanguagePill(code: String, caption: String) {
    Column(
        modifier = Modifier
            .background(ChaldeaPanelRaised, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(code, color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        Text(caption, color = ChaldeaMuted, fontSize = 10.sp)
    }
}

@Composable
private fun ProfileRow(
    profiles: List<ContentProfile>,
    selected: ContentProfile,
    onSelect: (ContentProfile) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        profiles.forEach { profile ->
            FilterChip(
                selected = selected == profile,
                onClick = { onSelect(profile) },
                label = {
                    Text(
                        when (profile) {
                            ContentProfile.DIALOGUE -> "Diálogo"
                            ContentProfile.NARRATION -> "Narración"
                            ContentProfile.THOUGHT -> "Pensamiento"
                            ContentProfile.ABILITY -> "Habilidad"
                        }
                    )
                }
            )
        }
    }
}

@Composable
private fun LibraryScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionHeading("Biblioteca", "Historial y recursos locales")
        Card(colors = CardDefaults.cardColors(containerColor = ChaldeaPanel)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Aún no hay traducciones guardadas", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    "El historial local se añadirá después de conectar el motor y definir el almacenamiento privado.",
                    color = ChaldeaMuted
                )
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = ChaldeaPanel)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Glosario Fate", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Recurso integrado en el proyecto · edición y búsqueda pendientes.", color = ChaldeaMuted)
            }
        }
    }
}

@Composable
private fun SettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var captureDiagnostic by remember { mutableStateOf("Todavía no hay una sesión OCR registrada.") }
    var shizukuStatus by remember { mutableStateOf(ShizukuDiagnosticsClient.status()) }
    var systemLogs by remember { mutableStateOf("") }
    var collecting by remember { mutableStateOf(false) }
    var events by remember { mutableStateOf(DiagnosticLog.read(context).takeLast(35).reversed()) }

    fun refreshDiagnostics() {
        val prefs = context.getSharedPreferences(
            FloatingTranslatorService.DIAGNOSTICS_PREFS,
            android.content.Context.MODE_PRIVATE
        )
        val status = prefs.getString(FloatingTranslatorService.DIAGNOSTICS_LAST_STATUS, null)
        val updated = prefs.getLong(FloatingTranslatorService.DIAGNOSTICS_UPDATED_AT, 0L)
        captureDiagnostic = if (status.isNullOrBlank()) {
            "Todavía no hay una sesión OCR registrada."
        } else {
            val time = if (updated > 0L) DateFormat.getTimeInstance().format(Date(updated)) else "hora desconocida"
            status + "\nActualizado: " + time
        }
        events = DiagnosticLog.read(context).takeLast(35).reversed()
        shizukuStatus = ShizukuDiagnosticsClient.status()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            val report = DiagnosticLog.exportText(context) +
                if (systemLogs.isBlank()) "" else "\n\nSHIZUKU LOGCAT\n" + systemLogs
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(report) }
                            ?: error("Android no pudo crear el archivo de informe.")
                    }
                }
                DiagnosticLog.record(
                    context,
                    "REPORT_EXPORT",
                    if (saved.isSuccess) "Informe diagnóstico exportado." else "No se pudo exportar el informe.",
                    level = if (saved.isSuccess) "INFO" else "ERROR",
                    details = saved.exceptionOrNull()?.message.orEmpty()
                )
                refreshDiagnostics()
            }
        }
    }

    LaunchedEffect(Unit) { refreshDiagnostics() }

    Column(
        modifier = modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionHeading("Diagnóstico", "Registro de captura, OCR, modelo y overlay")
        SettingsRow(
            "Modo normal",
            "Registra estados y errores sin Shizuku. No guarda capturas, texto reconocido, prompts ni traducciones."
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("SHIZUKU · DIAGNÓSTICO AVANZADO", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(shizukuStatus, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Permite consultar un fragmento limitado de logcat mediante un servicio autorizado. No es necesario para traducir.",
                    color = ChaldeaMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = {
                        shizukuStatus = ShizukuDiagnosticsClient.requestPermission()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Conectar / autorizar Shizuku")
                }
                Button(
                    onClick = {
                        scope.launch {
                            collecting = true
                            systemLogs = ShizukuDiagnosticsClient.collectRecentLogs(context)
                            collecting = false
                            DiagnosticLog.record(
                                context,
                                "SHIZUKU_LOGCAT",
                                "Consulta de logcat terminada.",
                                level = if (systemLogs.startsWith("No se pudo") || systemLogs.startsWith("Error")) "WARN" else "INFO",
                                details = "caracteres=" + systemLogs.length
                            )
                            refreshDiagnostics()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !collecting
                ) {
                    Text(if (collecting) "Consultando logcat…" else "Recoger logs avanzados")
                }
                if (systemLogs.isNotBlank()) {
                    Text("Resultado logcat", color = ChaldeaMint, fontWeight = FontWeight.SemiBold)
                    Text(systemLogs.take(5000), color = ChaldeaMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ÚLTIMO ESTADO", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(captureDiagnostic, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { refreshDiagnostics() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Actualizar diagnóstico")
                }
                Button(onClick = { exportLauncher.launch("chaldea-diagnostics.txt") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Exportar informe")
                }
                Button(
                    onClick = {
                        DiagnosticLog.clear(context)
                        systemLogs = ""
                        refreshDiagnostics()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Limpiar registro")
                }
            }
        }
        SectionHeading("Eventos recientes", "Los datos se guardan localmente, con un máximo de 250 eventos.")
        if (events.isEmpty()) {
            Text("Todavía no hay eventos. Activa el traductor flotante y vuelve aquí.", color = ChaldeaMuted)
        } else {
            events.forEach { event ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val time = if (event.timestamp > 0L) DateFormat.getTimeInstance().format(Date(event.timestamp)) else "--:--"
                        Text(time + " · " + event.level + " · " + event.stage, color = ChaldeaGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(event.message, color = Color.White, style = MaterialTheme.typography.bodySmall)
                        if (event.details.isNotBlank()) {
                            Text(event.details, color = ChaldeaMuted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        Text(
            "El informe incluye conteos, tiempos y errores técnicos. No incluye el contenido de FGO ni el texto OCR.",
            color = ChaldeaMuted,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun SettingsRow(title: String, detail: String) {
    Card(colors = CardDefaults.cardColors(containerColor = ChaldeaPanel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = ChaldeaGold, fontWeight = FontWeight.SemiBold)
            Text(detail, color = ChaldeaMuted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
