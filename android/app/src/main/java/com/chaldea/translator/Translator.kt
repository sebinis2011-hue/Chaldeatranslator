package com.chaldea.translator

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator as MlKitTranslator
import com.google.mlkit.nl.translate.TranslatorOptions

/**
 * Interfaz del traductor. Permite cambiar el motor (por ejemplo, el modelo
 * local 2B) sin tocar la interfaz de usuario.
 */
interface TranslationEngine {
    fun prepare(onReady: () -> Unit, onError: (Exception) -> Unit)
    fun translate(text: String, onResult: (String) -> Unit, onError: (Exception) -> Unit)
    fun close()
}

/**
 * Traduccion en el dispositivo con ML Kit. Los modelos son bilingues tomando
 * el ingles como pivote, asi que encadena japones -> ingles -> espanol.
 * Se descargan la primera vez y despues funcionan sin conexion.
 */
class OnDeviceTranslationEngine : TranslationEngine {

    private val japaneseToEnglish: MlKitTranslator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.JAPANESE)
            .setTargetLanguage(TranslateLanguage.ENGLISH)
            .build()
    )

    private val englishToSpanish: MlKitTranslator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.SPANISH)
            .build()
    )

    private val conditions: DownloadConditions = DownloadConditions.Builder().build()

    override fun prepare(onReady: () -> Unit, onError: (Exception) -> Unit) {
        japaneseToEnglish.downloadModelIfNeeded(conditions)
            .continueWithTask { englishToSpanish.downloadModelIfNeeded(conditions) }
            .addOnSuccessListener { onReady() }
            .addOnFailureListener { onError(it) }
    }

    override fun translate(
        text: String,
        onResult: (String) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        japaneseToEnglish.translate(text)
            .continueWithTask { englishToSpanish.translate(it.result) }
            .addOnSuccessListener { onResult(it) }
            .addOnFailureListener { onError(it) }
    }

    override fun close() {
        japaneseToEnglish.close()
        englishToSpanish.close()
    }
}
