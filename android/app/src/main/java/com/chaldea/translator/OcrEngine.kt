package com.chaldea.translator

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions

/**
 * OCR en el dispositivo con el modelo japones de ML Kit.
 * El modelo va incluido en la app: no necesita Play Services ni conexion.
 */
class OcrEngine(context: Context) {

    private val appContext = context.applicationContext
    private val recognizer: TextRecognizer =
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())

    fun recognize(
        uri: Uri,
        onResult: (String) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        val image = try {
            InputImage.fromFilePath(appContext, uri)
        } catch (error: Exception) {
            onError(error)
            return
        }

        recognizer.process(image)
            .addOnSuccessListener { onResult(it.text) }
            .addOnFailureListener { onError(it) }
    }

    fun close() {
        recognizer.close()
    }
}
