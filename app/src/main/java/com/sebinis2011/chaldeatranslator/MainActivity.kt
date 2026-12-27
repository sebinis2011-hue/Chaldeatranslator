package com.sebinis2011.chaldeatranslator

import android.os.Bundle
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.provider.Settings
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine
import com.sebinis2011.chaldeatranslator.inference.GgufHeaderValidator
import com.sebinis2011.chaldeatranslator.translation.ContentProfile
import com.sebinis2011.chaldeatranslator.translation.GlossarySync
import com.sebinis2011.chaldeatranslator.translation.GlossaryTerm
import com.sebinis2011.chaldeatranslator.translation.ModelCatalog
import com.sebinis2011.chaldeatranslator.translation.TermCandidate
import com.sebinis2011.chaldeatranslator.translation.UserGlossary
import com.sebinis2011.chaldeatranslator.translation.ModelSelection
import com.sebinis2011.chaldeatranslator.translation.TranslationInput
import com.sebinis2011.chaldeatranslator.translation.TranslationModelProfile
import com.sebinis2011.chaldeatranslator.translation.TranslationPipeline
import java.io.File
import java.nio.file.Files
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    GLOSSARY("Glosario", "G"),
    LIBRARY("Biblioteca", "B"),
    BENCHMARK("Pruebas", "P"),
    SETTINGS("Ajustes", "A")
}

/**
 * How much of the screen height is skipped before OCR. Widening the crop lets
 * the recognizer reach dialogue that sits above the usual lower third.
 */
private enum class RoiPreset(val label: String, val ratio: Float) {
    DIALOGUE("Diálogo inferior", 0.35f),
    WIDE("Amplio", 0.15f),
    FULL("Pantalla completa", 0f)
}

/**
 * Which OCR engine the floating service prepares. [FUSION] runs the project's
 * own MeikiOCR-first pipeline and falls back to PaddleOCR; [PADDLE] keeps the
 * previous PaddleOCR-only behaviour.
 */
private enum class OcrEngineOption(val label: String, val value: String) {
    FUSION("Meiki + Paddle", FloatingTranslatorService.OCR_ENGINE_FUSION),
    PADDLE("Solo PaddleOCR", FloatingTranslatorService.OCR_ENGINE_PADDLE)
}

/**
 * Language of the game screen. English (NA) goes directly to PaddleOCR;
 * Japanese and automatic use MeikiOCR with Paddle fallback unless low-RAM.
 */
private enum class SourceModeOption(val label: String, val value: Int) {
    AUTO("Automático", 0),
    ENGLISH("Inglés (NA)", 1),
    JAPANESE("Japonés (JP)", 2)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Los hilos se fijan al cargar el modelo nativo, así que se aplican
        // antes de crear el motor compartido.
        ChaldeaRuntime.applyPreferences(this)
        setContent { ChaldeaApp() }
    }
}

@Composable
private fun ChaldeaApp() {
    var section by remember { mutableStateOf(AppSection.TRANSLATE) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { ChaldeaRuntime.engine }
    val modelPrefs = remember {
        context.getSharedPreferences(ModelSelection.PREFS, android.content.Context.MODE_PRIVATE)
    }
    var selectedModelId by remember {
        mutableStateOf(
            modelPrefs.getString(ModelSelection.KEY_MODEL_ID, null)
                ?: ModelCatalog.defaultIdForLowMemory(FloatingTranslatorService.isLowMemoryDevice(context))
        )
    }
    var modelStatus by remember { mutableStateOf("Buscando el modelo guardado…") }
    var modelLoaded by remember { mutableStateOf(false) }
    var modelBusy by remember { mutableStateOf(false) }

    fun modelsDir() = File(context.filesDir, "models")

    // A single native engine holds one GGUF, so the previous model is always
    // unloaded before the new one is loaded.
    suspend fun activate(file: File, displayName: String) {
        modelBusy = true
        modelStatus = "Cargando $displayName…"
        try {
            if (engine.runtimeInfo().modelLoaded) {
                withContext(Dispatchers.IO) { engine.unloadModel() }
            }
            withContext(Dispatchers.IO) { engine.loadModel(file) }
            modelLoaded = true
            modelStatus = "$displayName · cargado."
        } catch (error: Exception) {
            modelLoaded = false
            modelStatus = error.message ?: "El modelo no se pudo cargar."
        } finally {
            modelBusy = false
        }
    }

    fun loadSelectedModel(id: String, announceMissing: Boolean) {
        scope.launch {
            val profile = ModelCatalog.byId(id)
            val resolved = withContext(Dispatchers.IO) {
                ModelSelection.resolveModelFile(
                    modelsDir(),
                    id,
                    modelPrefs.getString(ModelSelection.KEY_MODEL_PATH, null)
                )
            }
            if (resolved.isFile && resolved.length() > 0L) {
                modelLoaded = engine.runtimeInfo().modelLoaded
                modelStatus = "${profile.displayName} disponible. Se cargará al traducir para ahorrar RAM."
            } else if (announceMissing) {
                modelLoaded = false
                modelStatus = "Importa el GGUF de ${profile.displayName}."
            }
        }
    }

    // Restore the previously selected model after process death.
    LaunchedEffect(Unit) {
        loadSelectedModel(selectedModelId, announceMissing = true)
    }

    val onSelectProfile: (String) -> Unit = { id ->
        if (id != selectedModelId) {
            selectedModelId = id
            modelPrefs.edit().putString(ModelSelection.KEY_MODEL_ID, id).apply()
            loadSelectedModel(id, announceMissing = true)
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val profile = ModelCatalog.byId(selectedModelId)
            scope.launch {
                modelStatus = "Copiando el modelo al almacenamiento privado…"
                try {
                    val imported = withContext(Dispatchers.IO) {
                        val directory = modelsDir().apply { mkdirs() }
                        val destination = File(directory, profile.fileName)
                        val temporary = File(directory, "${profile.fileName}.importing")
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
                    modelPrefs.edit()
                        .putString(ModelSelection.KEY_MODEL_PATH, imported.absolutePath)
                        .putString(ModelSelection.KEY_MODEL_ID, profile.id)
                        .apply()
                    selectedModelId = profile.id
                    modelLoaded = false
                    modelStatus = "${profile.displayName} importado. Se cargará al traducir para ahorrar RAM."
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
                    modelBusy = modelBusy,
                    modelStatus = modelStatus,
                    profiles = ModelCatalog.profiles,
                    selectedModelId = selectedModelId,
                    onSelectProfile = onSelectProfile,
                    onChooseModel = {
                        modelPicker.launch(arrayOf("*/*"))
                    },
                    onStartFloatingTranslator = { startFloatingTranslator() }
                )
                AppSection.GLOSSARY -> GlossaryScreen(
                    modifier = Modifier.padding(padding)
                )
                AppSection.LIBRARY -> LibraryScreen(
                    modifier = Modifier.padding(padding)
                )
                AppSection.BENCHMARK -> BenchmarkScreen(
                    modifier = Modifier.padding(padding),
                    modelLoaded = modelLoaded,
                    modelDisplayName = ModelCatalog.byId(selectedModelId).displayName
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
    modelBusy: Boolean,
    modelStatus: String,
    profiles: List<TranslationModelProfile>,
    selectedModelId: String,
    onSelectProfile: (String) -> Unit,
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
    val activeModel = ModelCatalog.byId(selectedModelId)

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
            modelName = activeModel.displayName,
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
        SectionHeading("Modelo de traducción", "Un solo GGUF activo a la vez")
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                profiles.forEach { profile ->
                    val selected = profile.id == selectedModelId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) ChaldeaPanelRaised else Color.Transparent)
                            .clickable(enabled = !modelBusy) { onSelectProfile(profile.id) }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (selected) "●" else "○",
                            color = if (selected) ChaldeaMint else ChaldeaMuted
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(profile.displayName, color = Color.White, fontWeight = FontWeight.SemiBold)
                                if (profile.recommended) {
                                    Text(
                                        "RECOMENDADO",
                                        color = ChaldeaGold,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(top = 3.dp)
                                    )
                                }
                            }
                            Text(profile.note, color = ChaldeaMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Button(
                    onClick = onChooseModel,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !modelBusy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChaldeaPanelRaised,
                        contentColor = ChaldeaGold
                    )
                ) {
                    Text(if (modelBusy) "Cargando…" else "Importar GGUF para ${activeModel.displayName}")
                }
            }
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
                                    val selectedProfile = ModelCatalog.byId(selectedModelId)
                                    val modelFile = withContext(Dispatchers.IO) {
                                        ModelSelection.resolveModelFile(
                                            modelsDir(),
                                            selectedModelId,
                                            modelPrefs.getString(ModelSelection.KEY_MODEL_PATH, null)
                                        )
                                    }
                                    check(modelFile.isFile && modelFile.length() > 0L) {
                                        "Importa el GGUF de ${selectedProfile.displayName} antes de traducir."
                                    }
                                    if (!engine.runtimeInfo().modelLoaded) {
                                        activate(modelFile, selectedProfile.displayName)
                                    }
                                    check(engine.runtimeInfo().modelLoaded) {
                                        "No se pudo cargar el modelo GGUF."
                                    }
                                    modelLoaded = true
                                    status = if (review) "Traduciendo y preparando revisión auxiliar…" else "Traduciendo localmente…"
                                    val glossary = withContext(Dispatchers.IO) {
                                        UserGlossary.loadMerged(context)
                                    }
                                    val result = TranslationPipeline(engine, glossary).translate(
                                        TranslationInput(
                                            text = sourceText,
                                            profile = selectedProfile,
                                            requestReview = review,
                                            maxTokens = 768
                                        )
                                    )
                                    translation = result.translation
                                    reviewFeedback = result.review?.let { if (it.completed) it.feedback else (it.error ?: "La revisión no pudo completarse.") }.orEmpty()
                                    status = if (result.validation.valid) {
                                        "Traducción completada · Validación terminológica correcta."
                                    } else {
                                        "Traducción completada con alertas terminológicas."
                                    }
                                } catch (error: Exception) {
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
private fun RuntimeCard(status: String, modelName: String, detail: String) {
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
                Text(modelName, color = Color.White, fontWeight = FontWeight.SemiBold)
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
                Text("Revisa, confirma y exporta términos en la pestaña Glosario.", color = ChaldeaMuted)
            }
        }
    }
}

@Composable
private fun BenchmarkScreen(
    modifier: Modifier = Modifier,
    modelLoaded: Boolean,
    modelDisplayName: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var uris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var progressDone by remember { mutableStateOf(0) }
    var progressTotal by remember { mutableStateOf(0) }
    var progressLabel by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<BenchmarkReport?>(null) }
    var reportText by remember { mutableStateOf("") }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { picked ->
        if (picked.isNotEmpty()) {
            uris = picked
            report = null
            reportText = ""
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionHeading("Prueba por lotes", "OCR + traducción seguidos, como en el servicio")
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Selecciona varias capturas de FGO (Fuyuki → Babilonia). El runner aplica " +
                        "el mismo recorte, OCR y traducción que el traductor flotante y mide el " +
                        "tiempo por imagen.",
                    color = ChaldeaMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    if (modelLoaded) "Modelo listo: $modelDisplayName"
                    else "Sin modelo cargado: importa el GGUF en la pestaña Traducir.",
                    color = if (modelLoaded) ChaldeaMint else ChaldeaGold,
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = { imagePicker.launch(arrayOf("image/*")) },
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChaldeaPanelRaised,
                        contentColor = ChaldeaGold
                    )
                ) {
                    Text(if (uris.isEmpty()) "Elegir imágenes" else "Cambiar imágenes (${uris.size})")
                }
                if (uris.isNotEmpty()) {
                    Text(
                        "${uris.size} imagen(es) seleccionada(s)",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Button(
                    onClick = {
                        scope.launch {
                            running = true
                            progressDone = 0
                            progressTotal = uris.size
                            progressLabel = ""
                            report = null
                            reportText = ""
                            try {
                                val result = BatchBenchmark.run(
                                    context,
                                    uris,
                                    modelDisplayName
                                ) { done, total, current ->
                                    progressDone = done
                                    progressTotal = total
                                    progressLabel = current
                                }
                                report = result
                                reportText = result.toText()
                            } catch (error: Exception) {
                                reportText = "La prueba falló: ${error.message ?: error.javaClass.simpleName}"
                            } finally {
                                running = false
                            }
                        }
                    },
                    enabled = !running && uris.isNotEmpty() && modelLoaded,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChaldeaMint,
                        contentColor = ChaldeaNavy
                    )
                ) {
                    Text(if (running) "Procesando…" else "Ejecutar prueba", fontWeight = FontWeight.Bold)
                }
                if (running || (progressTotal > 0 && progressDone > 0)) {
                    Text(
                        if (running) "$progressDone/$progressTotal · $progressLabel"
                        else "Completado: $progressDone/$progressTotal",
                        color = ChaldeaMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        report?.let { current ->
            Card(
                colors = CardDefaults.cardColors(containerColor = ChaldeaPanelRaised),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text("RESUMEN", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    Text("Motor OCR: ${current.engineId}", color = ChaldeaMuted, fontSize = 11.sp)
                    Text(
                        "Imágenes ${current.results.size} · OK ${current.okCount} · error ${current.errorCount}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "OCR medio ${current.ocrAverageMillis} ms · Traducción media " +
                            "${current.translateAverageMillis} ms",
                        color = ChaldeaMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Media ${current.perImageAverageMillis} ms/imagen · ${current.imagesPerMinute} img/min",
                        color = ChaldeaMint,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        if (reportText.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("INFORME", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    Text(reportText, color = Color.White, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Chaldea informe", reportText))
                                Toast.makeText(context, "Informe copiado", Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ChaldeaPanelRaised,
                                contentColor = ChaldeaGold
                            )
                        ) {
                            Text("Copiar")
                        }
                        Button(
                            onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, reportText)
                                }
                                context.startActivity(Intent.createChooser(share, "Compartir informe"))
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ChaldeaPanelRaised,
                                contentColor = ChaldeaMint
                            )
                        ) {
                            Text("Compartir")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var captureDiagnostic by remember { mutableStateOf("Todavía no hay una sesión OCR registrada.") }
    var translationDiagnostic by remember { mutableStateOf("Todavía no hay una traducción registrada.") }
    val capturePrefs = remember {
        context.getSharedPreferences(
            FloatingTranslatorService.DIAGNOSTICS_PREFS,
            android.content.Context.MODE_PRIVATE
        )
    }
    var roiTopRatio by remember {
        mutableStateOf(
            capturePrefs.getFloat(
                FloatingTranslatorService.PREF_ROI_TOP_RATIO,
                FloatingTranslatorService.DEFAULT_ROI_TOP_RATIO
            )
        )
    }
    var threads by remember { mutableStateOf(ChaldeaPrefs.threads(context)) }
    var correctOcr by remember { mutableStateOf(ChaldeaPrefs.correctOcr(context)) }
    var learnTerms by remember { mutableStateOf(ChaldeaPrefs.learnTerms(context)) }
    var syncUrl by remember { mutableStateOf(ChaldeaPrefs.syncUrl(context)) }
    var syncBusy by remember { mutableStateOf(false) }
    var syncStatus by remember { mutableStateOf("") }
    val selectedModelName = remember {
        val prefs = context.getSharedPreferences(ModelSelection.PREFS, android.content.Context.MODE_PRIVATE)
        ModelCatalog.byId(
            prefs.getString(ModelSelection.KEY_MODEL_ID, null)
                ?: ModelCatalog.defaultIdForLowMemory(FloatingTranslatorService.isLowMemoryDevice(context))
        ).displayName
    }
    val ocrEnginePrefs = remember {
        context.getSharedPreferences(
            FloatingTranslatorService.OCR_ENGINE_PREFS,
            android.content.Context.MODE_PRIVATE
        )
    }
    var ocrEngine by remember {
        val defaultEngine = FloatingTranslatorService.defaultOcrEngine(context)
        val savedEngine = ocrEnginePrefs.getString(FloatingTranslatorService.PREF_OCR_ENGINE, null)
        mutableStateOf(
            if (FloatingTranslatorService.isLowMemoryDevice(context)) defaultEngine
            else savedEngine ?: defaultEngine
        )
    }
    var sourceMode by remember {
        mutableStateOf(ocrEnginePrefs.getInt(FloatingTranslatorService.PREF_SOURCE_MODE, 0))
    }
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(
            FloatingTranslatorService.DIAGNOSTICS_PREFS,
            android.content.Context.MODE_PRIVATE
        )
        while (true) {
            val status = prefs.getString(FloatingTranslatorService.DIAGNOSTICS_LAST_STATUS, null)
            val updated = prefs.getLong(FloatingTranslatorService.DIAGNOSTICS_UPDATED_AT, 0L)
            captureDiagnostic = if (status.isNullOrBlank()) {
                "Todavía no hay una sesión OCR registrada."
            } else {
                val time = if (updated > 0L) DateFormat.getTimeInstance().format(Date(updated)) else "hora desconocida"
                "$status\nActualizado: $time"
            }
            val translation =
                prefs.getString(FloatingTranslatorService.DIAGNOSTICS_LAST_TRANSLATION, null)
            val translationUpdated =
                prefs.getLong(FloatingTranslatorService.DIAGNOSTICS_TRANSLATION_UPDATED_AT, 0L)
            translationDiagnostic = if (translation.isNullOrBlank()) {
                "Todavía no hay una traducción registrada. Activa el traductor flotante sobre el juego."
            } else {
                val time = if (translationUpdated > 0L) {
                    DateFormat.getTimeInstance().format(Date(translationUpdated))
                } else {
                    "hora desconocida"
                }
                "$translation\nActualizado: $time"
            }
            delay(2000)
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionHeading("Ajustes", "Privacidad y funcionamiento")
        SettingsRow("Procesamiento", "OCR y traducción se ejecutan localmente")
        SettingsRow("Conexión", "No se necesita Termux, API local ni clave X-API-Key")
        SettingsRow("Modelo", "$selectedModelName · GGUF local mediante llama.cpp/JNI")
        SettingsRow("Datos", "No se guardan capturas ni texto OCR en el diagnóstico")

        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("RENDIMIENTO", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(
                    "Núcleos usados en la inferencia. En procesadores big.LITTLE conviene usar solo los núcleos grandes (Auto los detecta).",
                    color = ChaldeaMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ChaldeaPrefs.THREADS_AUTO to "Auto",
                        2 to "2",
                        4 to "4",
                        6 to "6"
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = threads == value,
                            onClick = {
                                threads = value
                                ChaldeaPrefs.setThreads(context, value)
                            },
                            label = { Text(label) }
                        )
                    }
                }
                Text(
                    "Se aplica al reiniciar la app (los hilos se fijan al cargar el modelo).",
                    color = ChaldeaMuted,
                    fontSize = 10.sp
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                ToggleRow(
                    title = "Corrección OCR previa",
                    detail = "Limpia artefactos de lectura antes de traducir. Mejora la calidad pero añade una pasada de inferencia por línea.",
                    checked = correctOcr,
                    onCheckedChange = {
                        correctOcr = it
                        ChaldeaPrefs.setCorrectOcr(context, it)
                    }
                )
                ToggleRow(
                    title = "Aprender términos de la pantalla",
                    detail = "Propone nombres detectados para añadirlos al glosario. Nada se guarda sin tu confirmación.",
                    checked = learnTerms,
                    onCheckedChange = {
                        learnTerms = it
                        ChaldeaPrefs.setLearnTerms(context, it)
                    }
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("GLOSARIO POR INTERNET (OPCIONAL)", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(
                    "Desactivado por defecto. Acepta tu propio JSON {\"terms\":[…]} o el export de Servants de Atlas Academy; la app empareja JP e inglés y fusiona los nombres localmente.",
                    color = ChaldeaMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = syncUrl,
                    onValueChange = { syncUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("https://api.atlasacademy.io/export/JP/nice_servant.json") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                Button(
                    onClick = {
                        val url = syncUrl.trim()
                        ChaldeaPrefs.setSyncUrl(context, url)
                        if (url.isBlank()) {
                            syncStatus = "Escribe una URL para descargar."
                        } else {
                            scope.launch {
                                syncBusy = true
                                syncStatus = "Descargando y fusionando…"
                                try {
                                    val added = GlossarySync.download(context, url)
                                    syncStatus = if (added > 0) {
                                        "Se añadieron $added términos nuevos."
                                    } else {
                                        "No había términos nuevos que fusionar."
                                    }
                                } catch (error: Exception) {
                                    syncStatus = error.message ?: "No se pudo descargar el glosario."
                                } finally {
                                    syncBusy = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !syncBusy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChaldeaPanelRaised,
                        contentColor = ChaldeaGold
                    )
                ) {
                    Text(if (syncBusy) "Descargando…" else "Descargar y fusionar")
                }
                if (syncStatus.isNotBlank()) {
                    Text(syncStatus, color = ChaldeaMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("ÁREA DE CAPTURA OCR", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(
                    "Si solo se traduce una parte del diálogo, amplía la zona capturada.",
                    color = ChaldeaMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RoiPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = roiTopRatio == preset.ratio,
                            onClick = {
                                roiTopRatio = preset.ratio
                                capturePrefs.edit()
                                    .putFloat(FloatingTranslatorService.PREF_ROI_TOP_RATIO, preset.ratio)
                                    .apply()
                            },
                            label = { Text(preset.label) }
                        )
                    }
                }
                Text(
                    "Se aplica la próxima vez que actives el traductor flotante.",
                    color = ChaldeaMuted,
                    fontSize = 10.sp
                )
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("MOTOR OCR", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(
                    "Fusión propia (MeikiOCR + PaddleOCR) o solo PaddleOCR.",
                    color = ChaldeaMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                val availableOcrOptions = if (FloatingTranslatorService.isLowMemoryDevice(context)) {
                    listOf(OcrEngineOption.PADDLE)
                } else {
                    OcrEngineOption.entries
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    availableOcrOptions.forEach { option ->
                        FilterChip(
                            selected = ocrEngine == option.value,
                            onClick = {
                                ocrEngine = option.value
                                ocrEnginePrefs.edit()
                                    .putString(FloatingTranslatorService.PREF_OCR_ENGINE, option.value)
                                    .apply()
                            },
                            label = { Text(option.label) }
                        )
                    }
                }
                Text(
                    if (FloatingTranslatorService.isLowMemoryDevice(context)) {
                        "Modo de poca memoria: se utiliza solo PaddleOCR con un hilo de inferencia para reducir el consumo. La traducción GGUF sigue necesitando memoria adicional."
                    } else {
                        "La fusión usa MeikiOCR primero y recurre a PaddleOCR si no detecta texto; si MeikiOCR no se puede preparar, cae a PaddleOCR. Se aplica la próxima vez que actives el traductor flotante."
                    },
                    color = ChaldeaMuted,
                    fontSize = 10.sp
                )
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("IDIOMA DE LA PANTALLA", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(
                    "Inglés usa ML Kit (Google, propietario) con respaldo al motor principal; japonés y automático usan el motor principal.",
                    color = ChaldeaMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SourceModeOption.entries.forEach { option ->
                        FilterChip(
                            selected = sourceMode == option.value,
                            onClick = {
                                sourceMode = option.value
                                ocrEnginePrefs.edit()
                                    .putInt(FloatingTranslatorService.PREF_SOURCE_MODE, option.value)
                                    .apply()
                            },
                            label = { Text(option.label) }
                        )
                    }
                }
                Text(
                    "Se aplica la próxima vez que actives el traductor flotante.",
                    color = ChaldeaMuted,
                    fontSize = 10.sp
                )
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("ÚLTIMO DIAGNÓSTICO OCR", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(captureDiagnostic, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = ChaldeaPanel),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("ÚLTIMO DIAGNÓSTICO DE TRADUCCIÓN", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(translationDiagnostic, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text(
            "El diagnóstico guarda estados, conteos, tiempos y errores. No conserva capturas ni el contenido reconocido. La precisión, memoria, temperatura e interacción deben validarse en el dispositivo.",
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

@Composable
private fun ToggleRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(detail, color = ChaldeaMuted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun GlossaryScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<TermCandidate>>(emptyList()) }
    var learned by remember { mutableStateOf<List<GlossaryTerm>>(emptyList()) }
    var mergedCount by remember { mutableStateOf(0) }
    var exportStatus by remember { mutableStateOf("") }
    var reloadKey by remember { mutableStateOf(0) }
    val targetEdits = remember { mutableStateMapOf<String, String>() }
    val modeEdits = remember { mutableStateMapOf<String, String>() }

    LaunchedEffect(reloadKey) {
        val snapshot = withContext(Dispatchers.IO) {
            Triple(
                UserGlossary.candidates(context),
                UserGlossary.userTerms(context),
                UserGlossary.loadMerged(context).terms.size
            )
        }
        pending = snapshot.first
        learned = snapshot.second
        mergedCount = snapshot.third
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val markdown = UserGlossary.exportMarkdown(context)
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            output.write(markdown.toByteArray(Charsets.UTF_8))
                        } ?: error("No se pudo abrir el archivo de destino.")
                    }
                    exportStatus = "Glosario exportado como Markdown."
                } catch (error: Exception) {
                    exportStatus = error.message ?: "No se pudo exportar el glosario."
                }
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionHeading("Glosario", "Aprendizaje local · confirma antes de guardar")
        Card(colors = CardDefaults.cardColors(containerColor = ChaldeaPanel), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("RESUMEN", color = ChaldeaGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(
                    "Términos activos: $mergedCount\nAprendidos por ti: ${learned.size}\nCandidatos pendientes: ${pending.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = { exportLauncher.launch("chaldea_glossary.md") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChaldeaPanelRaised,
                        contentColor = ChaldeaGold
                    )
                ) {
                    Text("Exportar glosario (.md)")
                }
                if (exportStatus.isNotBlank()) {
                    Text(exportStatus, color = ChaldeaMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        SectionHeading("Candidatos pendientes", "Detectados en pantalla; confirma o descarta")
        if (pending.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = ChaldeaPanel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No hay términos pendientes.", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Activa el traductor flotante para que la app proponga nombres desde la pantalla.",
                        color = ChaldeaMuted
                    )
                }
            }
        } else {
            pending.forEach { candidate ->
                CandidateCard(
                    candidate = candidate,
                    target = targetEdits[candidate.source] ?: candidate.target,
                    mode = modeEdits[candidate.source] ?: candidate.mode,
                    onTargetChange = { targetEdits[candidate.source] = it },
                    onModeChange = { modeEdits[candidate.source] = it },
                    onConfirm = {
                        val resolvedTarget = (targetEdits[candidate.source] ?: candidate.target).trim()
                        val resolvedMode = modeEdits[candidate.source] ?: candidate.mode
                        if (resolvedTarget.isNotBlank()) {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    UserGlossary.confirmCandidate(context, candidate, resolvedTarget, resolvedMode)
                                }
                                reloadKey++
                            }
                        }
                    },
                    onDiscard = {
                        scope.launch {
                            withContext(Dispatchers.IO) { UserGlossary.removeCandidate(context, candidate.source) }
                            reloadKey++
                        }
                    }
                )
            }
        }

        if (learned.isNotEmpty()) {
            SectionHeading("Términos aprendidos", "Se aplican a la traducción junto al glosario integrado")
            Card(colors = CardDefaults.cardColors(containerColor = ChaldeaPanel)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    learned.forEach { term ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    term.source.joinToString(", "),
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "→ ${term.target} · ${term.mode}",
                                    color = ChaldeaMuted,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Text(
                                "Quitar",
                                color = ChaldeaGold,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { UserGlossary.removeTerm(context, term.id) }
                                            reloadKey++
                                        }
                                    }
                                    .padding(start = 12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CandidateCard(
    candidate: TermCandidate,
    target: String,
    mode: String,
    onTargetChange: (String) -> Unit,
    onModeChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDiscard: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = ChaldeaPanel), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(candidate.source, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("visto ${candidate.hits}×", color = ChaldeaMuted, fontSize = 11.sp)
            }
            OutlinedTextField(
                value = target,
                onValueChange = onTargetChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Traducción canónica en español") },
                label = { Text("Destino") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "fixed" to "Fijo",
                    "preserve" to "Conservar",
                    "contextual" to "Contextual"
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = mode == value,
                        onClick = { onModeChange(value) },
                        label = { Text(label) }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onConfirm,
                    enabled = target.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChaldeaGold,
                        contentColor = ChaldeaNavy
                    )
                ) {
                    Text("Guardar término", fontWeight = FontWeight.Bold)
                }
                Text(
                    "Descartar",
                    color = ChaldeaMuted,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable { onDiscard() }
                        .padding(horizontal = 12.dp, vertical = 14.dp)
                )
            }
        }
    }
}
