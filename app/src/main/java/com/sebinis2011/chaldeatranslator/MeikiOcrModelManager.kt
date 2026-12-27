package com.sebinis2011.chaldeatranslator

import android.content.Context
import dev.chaldea.ocr.meiki.MeikiModelFiles
import dev.chaldea.ocr.meiki.MeikiOnnxOcrEngine
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Downloads the pinned MeikiOCR ONNX models once and verifies each SHA-256 digest.
 *
 * The models are published by the MeikiOCR project
 * (https://github.com/rtr46/meikiocr) on Hugging Face under LGPL-3.0. Revisions are
 * pinned so a rolling "main" cannot silently change the weights.
 */
object MeikiOcrModelManager {
    private const val DETECTOR_REVISION = "a9cffa4f60cbf72ddb87edf19c6f98a01cd042e6"
    private const val RECOGNITION_REVISION = "a28cf5874dc2438ebb1c86336be26bcec51e3375"

    private const val DETECTOR_SHA = "40b6a016667745cae7d3055929ae3b8b1e7716aac795f5904cd3c2c7c3b8404b"
    private const val HORIZONTAL_SHA = "3e96bc772fbee9717e536a6353032bb944c3382dd2f6960ef4890decda43b000"
    private const val VERTICAL_SHA = "2c2a83a23bc3b7e6c63962175f507ecc6c5e85cc174f17bdec37d9bbd0bf895a"

    private val expected = mapOf(
        "det.onnx" to DETECTOR_SHA,
        "rec.onnx" to HORIZONTAL_SHA,
        "vrec.onnx" to VERTICAL_SHA,
    )

    suspend fun createEngine(context: Context): MeikiOnnxOcrEngine = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "ocr/meiki-v0")
        val base = "https://huggingface.co/"
        downloadVerified(
            base + "rtr46/meiki.text.detect.v0/resolve/$DETECTOR_REVISION/meiki.text.detect.v0.1.960x544.onnx",
            File(root, "det.onnx"),
            DETECTOR_SHA,
        )
        downloadVerified(
            base + "rtr46/meiki.txt.recognition.v0/resolve/$RECOGNITION_REVISION/meiki.text.rec.v0.960x32.onnx",
            File(root, "rec.onnx"),
            HORIZONTAL_SHA,
        )
        downloadVerified(
            base + "rtr46/meiki.txt.recognition.v0/resolve/$RECOGNITION_REVISION/meiki.text.rec.v0.vertical.32x480.onnx",
            File(root, "vrec.onnx"),
            VERTICAL_SHA,
        )
        val ocrThreads = if (ChaldeaPrefs.isLowMemoryDevice(context)) 1 else 2
        MeikiOnnxOcrEngine(MeikiModelFiles(root, expectedSha256 = expected), numThreads = ocrThreads)
    }

    private fun downloadVerified(url: String, destination: File, expectedSha: String) {
        if (destination.isFile && sha256(destination) == expectedSha) return
        destination.parentFile?.mkdirs()
        val temporary = File(destination.parentFile, destination.name + ".download")
        temporary.delete()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 90000
            instanceFollowRedirects = true
            requestMethod = "GET"
        }
        try {
            connection.connect()
            check(connection.responseCode in 200..299) { "Descarga OCR HTTP ${connection.responseCode}: ${destination.name}" }
            val digest = MessageDigest.getInstance("SHA-256")
            connection.inputStream.buffered().use { input ->
                FileOutputStream(temporary).buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(actual == expectedSha) { "SHA-256 incorrecto para ${destination.name}" }
            check(temporary.renameTo(destination)) { "No se pudo guardar ${destination.name}" }
        } finally {
            connection.disconnect()
            temporary.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
