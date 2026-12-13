package com.sebinis2011.chaldeatranslator

import android.content.Context
import dev.chaldea.ocr.paddle.PaddleModelFiles
import dev.chaldea.ocr.paddle.PaddleOcrEngine
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Downloads pinned PP-OCRv6-small models once and verifies each SHA-256 digest. */
object PaddleOcrModelManager {
    private const val DETECTOR_REVISION = "28fe5895c24fd108c19eb3e8479f4ab385fbfc62"
    private const val RECOGNIZER_REVISION = "b8f84f0b80c529de40b4fbb3544b84fa7233a513"
    private const val DETECTOR_SHA = "d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e"
    private const val RECOGNIZER_SHA = "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634"
    private const val DICTIONARY_SHA = "ab078671bb49f06228eadccd34f1bb501e157f7a047095ffb943ba81512c77d1"

    private val expected = mapOf(
        "det/inference.onnx" to DETECTOR_SHA,
        "rec/inference.onnx" to RECOGNIZER_SHA,
        "rec/inference.yml" to DICTIONARY_SHA
    )

    suspend fun createEngine(context: Context): PaddleOcrEngine = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "ocr/pp-ocrv6-small")
        val base = "https://huggingface.co/"
        downloadVerified(base + "PaddlePaddle/PP-OCRv6_small_det_onnx/resolve/$DETECTOR_REVISION/inference.onnx", File(root, "det/inference.onnx"), DETECTOR_SHA)
        downloadVerified(base + "PaddlePaddle/PP-OCRv6_small_rec_onnx/resolve/$RECOGNIZER_REVISION/inference.onnx", File(root, "rec/inference.onnx"), RECOGNIZER_SHA)
        downloadVerified(base + "PaddlePaddle/PP-OCRv6_small_rec_onnx/resolve/$RECOGNIZER_REVISION/inference.yml", File(root, "rec/inference.yml"), DICTIONARY_SHA)
        PaddleOcrEngine(PaddleModelFiles(root, expectedSha256 = expected), numThreads = 2)
    }

    private fun downloadVerified(url: String, destination: File, expectedSha: String) {
        if (destination.isFile && sha256(destination) == expectedSha) return
        destination.parentFile?.mkdirs()
        val temporary = File(destination.parentFile, destination.name + ".download")
        var offset = temporary.length()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 90000
            instanceFollowRedirects = true
            requestMethod = "GET"
            if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
        }
        try {
            connection.connect()
            val response = connection.responseCode
            if (response == HttpURLConnection.HTTP_REQUESTED_RANGE_NOT_SATISFIABLE && offset > 0L) {
                if (temporary.isFile && sha256(temporary) == expectedSha) {
                    destination.delete()
                    check(temporary.renameTo(destination)) { "No se pudo guardar ${destination.name}" }
                    return
                }
                temporary.delete()
                error("El servidor rechazó el rango y el archivo parcial no está completo: ${destination.name}")
            }
            check(response == HttpURLConnection.HTTP_OK || response == HttpURLConnection.HTTP_PARTIAL) {
                "Descarga OCR HTTP $response: ${destination.name}"
            }
            val append = response == HttpURLConnection.HTTP_PARTIAL
            if (append) {
                val contentRange = connection.getHeaderField("Content-Range").orEmpty()
                check(contentRange.startsWith("bytes $offset-")) {
                    "Rango de descarga inesperado para ${destination.name}: $contentRange"
                }
            } else {
                offset = 0L
                temporary.delete()
            }
            val digest = MessageDigest.getInstance("SHA-256")
            if (append && offset > 0L) {
                temporary.inputStream().buffered().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
            }
            connection.inputStream.buffered().use { input ->
                FileOutputStream(temporary, append).buffered().use { output ->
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
            if (actual != expectedSha) {
                temporary.delete()
                error("SHA-256 incorrecto para ${destination.name}")
            }
            destination.delete()
            check(temporary.renameTo(destination)) { "No se pudo guardar ${destination.name}" }
        } finally {
            connection.disconnect()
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
