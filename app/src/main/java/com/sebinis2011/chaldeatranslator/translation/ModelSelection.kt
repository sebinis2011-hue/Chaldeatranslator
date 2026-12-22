package com.sebinis2011.chaldeatranslator.translation

import java.io.File

/**
 * Resolves which GGUF file the app should load from the persisted model choice.
 *
 * The selected model id and the absolute path of the last successfully imported
 * file are stored in preferences. Resolution is deliberately defensive: a
 * previously working model must never become unreachable because a newer entry
 * is missing from disk.
 */
object ModelSelection {
    const val PREFS = "chaldea_model"
    const val KEY_MODEL_ID = "model_id"
    const val KEY_MODEL_PATH = "model_path"

    /** Legacy file name used before the catalog existed. */
    const val LEGACY_FILE_NAME = "index-translate-2b.gguf"

    /**
     * Picks the model file to load:
     * 1. the selected profile's file inside [modelsDir] when present,
     * 2. the last imported path if it still exists (custom or legacy import),
     * 3. the legacy file as a final fallback,
     * 4. otherwise the expected path for the selected profile (for the error message).
     */
    fun resolveModelFile(modelsDir: File, selectedId: String?, savedPath: String?): File {
        val profile = ModelCatalog.byId(selectedId)
        val expected = File(modelsDir, profile.fileName)
        if (expected.isFile && expected.length() > 0L) return expected
        savedPath?.let { path ->
            if (path.isNotBlank()) {
                val saved = File(path)
                if (saved.isFile && saved.length() > 0L) return saved
            }
        }
        val legacy = File(modelsDir, LEGACY_FILE_NAME)
        if (legacy.isFile && legacy.length() > 0L) return legacy
        return expected
    }
}
