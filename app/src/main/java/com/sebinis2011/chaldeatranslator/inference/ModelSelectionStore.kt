package com.sebinis2011.chaldeatranslator.inference

import android.content.Context
import com.sebinis2011.chaldeatranslator.translation.ModelId
import com.sebinis2011.chaldeatranslator.translation.TranslationModelCatalog
import com.sebinis2011.chaldeatranslator.translation.TranslationModelSpec
import java.io.File

/** Persists model selection and per-model imports in app-private storage. */
class ModelSelectionStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun selectedModel(): ModelId =
        TranslationModelCatalog.parse(preferences.getString(KEY_SELECTED_MODEL, null))

    fun select(modelId: ModelId) {
        TranslationModelCatalog.get(modelId)
        preferences.edit().putString(KEY_SELECTED_MODEL, modelId.value).apply()
    }

    fun modelFile(spec: TranslationModelSpec): File =
        File(File(appContext.filesDir, MODEL_DIRECTORY), spec.fileName)

    fun isImported(spec: TranslationModelSpec): Boolean {
        val file = modelFile(spec)
        return file.isFile && file.length() >= 8L
    }

    fun importedModels(): Set<ModelId> =
        TranslationModelCatalog.all.filter(::isImported).map { it.id }.toSet()

    companion object {
        const val PREFERENCES = "chaldea_model_catalog"
        const val KEY_SELECTED_MODEL = "selected_model_id"
        const val MODEL_DIRECTORY = "models"
    }
}
