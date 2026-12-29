package com.sebinis2011.chaldeatranslator.translation

/**
 * A supported local GGUF translation model.
 *
 * Only metadata that is certain is stored here: the stable id, the display
 * name and the private file name the imported weights are stored under. No
 * download URL or license text is baked in, because the weights are provided
 * by the user and are not redistributed with the app.
 */
data class TranslationModelProfile(
    val id: String,
    val displayName: String,
    val fileName: String,
    val note: String,
    val recommended: Boolean = false,
)

/**
 * Registry of the translation models the app can activate. The native engine
 * still loads exactly one model at a time; this only decides which GGUF file
 * is imported and restored on startup.
 */
object ModelCatalog {
    val profiles: List<TranslationModelProfile> = listOf(
        TranslationModelProfile(
            id = "hy-mt3-1.8b",
            displayName = "Hy-MT3 1.8B",
            fileName = "hy-mt3-1.8b.gguf",
            note = "Recomendado para CPU: rápido y ligero. Usa Q4_K_M para más velocidad o Q8_0 para más calidad.",
            recommended = true,
        ),
        TranslationModelProfile(
            id = "index-translate-2b",
            displayName = "Index Translate 2B",
            fileName = "index-translate-2b.gguf",
            note = "Modelo literario de mayor tamaño, algo más lento.",
        ),
        TranslationModelProfile(
            id = "qwen2.5-0.5b-q4",
            displayName = "Qwen2.5 0.5B Q4_0 (experimental)",
            fileName = "qwen2.5-0.5b-instruct-q4_0.gguf",
            note = "Opción compacta para Android de poca RAM. Multilingüe general, no afinada específicamente para traducir Fate; comprueba la calidad antes de usarla en diálogos importantes.",
        ),
    )

    val defaultId: String = profiles.first { it.recommended }.id
    const val LOW_MEMORY_ID = "qwen2.5-0.5b-q4"

    fun defaultIdForLowMemory(lowMemory: Boolean): String =
        if (lowMemory) LOW_MEMORY_ID else defaultId

    /**
     * Los GGUF de traducción de este catálogo son modelos de instrucciones que
     * esperan su propia plantilla de chat (Hy-MT3 la aplica con `--jinja`;
     * Index-Translate y Qwen2.5 son instruct). Se activa la plantilla declarada
     * por el propio GGUF; si el archivo no trae ninguna, el motor nativo usa el
     * prompt tal cual, así que no hay riesgo de inventarse un formato.
     */
    fun requiresChatTemplate(fileName: String): Boolean {
        val name = fileName.lowercase()
        return name.contains("qwen") ||
            name.contains("instruct") ||
            name.contains("hy-mt") ||
            name.contains("index-translate")
    }

    fun byId(id: String?): TranslationModelProfile =
        profiles.firstOrNull { it.id == id } ?: profiles.first { it.id == defaultId }
}
