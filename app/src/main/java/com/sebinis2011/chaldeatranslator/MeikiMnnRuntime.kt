package com.sebinis2011.chaldeatranslator

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Experimental Meiki MNN runtime: fetch pinned community-converted weights,
 * verify their digests, inspect tensor contracts, and expose one-session-at-a-time
 * CPU inference. The OCR adapter remains experimental pending device validation.
 */
object MeikiMnnRuntime {
    private const val REPOSITORY = "https://huggingface.co/JEMUAI/meikiocr-mnn/resolve/main/"
    private const val DETECTOR_SHA = "bbb8356a971d18289bbb4232e7dd682c5a746efd3165468e08b084eaac630a73"
    private const val READER_SHA = "47a949588f3b1284679f0a3fa474f8913351994dba30a1995dc87b3880e98a16"

    init {
        System.loadLibrary("chaldea-llama")
    }

    private external fun nativeInspectModel(modelPath: String): String
    private external fun nativeInferModel(modelPath: String, image: FloatArray, targetSizes: IntArray): String

    data class ModelFiles(val detector: File, val horizontalReader: File)

    suspend fun ensureModels(context: Context): ModelFiles = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "ocr/meiki-mnn-3.6.2")
        val detector = File(root, "detector.fp16.mnn")
        val reader = File(root, "reader.fp16.mnn")
        downloadVerified(detector.name, detector, DETECTOR_SHA)
        downloadVerified(reader.name, reader, READER_SHA)
        ModelFiles(detector, reader)
    }

    internal fun infer(model: File, image: FloatArray, targetSizes: IntArray): JSONObject {
        val result = JSONObject(nativeInferModel(model.absolutePath, image, targetSizes))
        check(result.optBoolean("ok")) { result.optString("error", "MNN inference failed") }
        return result.getJSONObject("outputs")
    }

    suspend fun inspectPinnedModels(context: Context): String = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "ocr/meiki-mnn-3.6.2")
        val detector = inspectAsset(
            context = context,
            label = "detector",
            file = File(root, "detector.fp16.mnn"),
            sha256 = DETECTOR_SHA
        )
        // Detector session is fully released before the reader is opened. This
        // keeps native session memory bounded on lower-memory Android devices.
        val reader = inspectAsset(
            context = context,
            label = "horizontal_reader",
            file = File(root, "reader.fp16.mnn"),
            sha256 = READER_SHA
        )
        JSONObject()
            .put("ok", detector.optBoolean("ok") && reader.optBoolean("ok"))
            .put("runtime", "MNN 3.6.2")
            .put("backend", "cpu")
            .put("inspection_order", "sequential; one native session at a time")
            .put("note", "Model loading and tensor inspection only; no image inference yet.")
            .put("detector", detector)
            .put("horizontal_reader", reader)
            .toString(2)
    }

    private fun inspectAsset(
        context: Context,
        label: String,
        file: File,
        sha256: String
    ): JSONObject = try {
        downloadVerified(file.name, file, sha256)
        inspectOne(label, file)
    } catch (error: Exception) {
        JSONObject()
            .put("ok", false)
            .put("model", label)
            .put("error", error.message ?: "Unknown model inspection error")
    }

    private fun inspectOne(label: String, file: File): JSONObject {
        val result = JSONObject(nativeInspectModel(file.absolutePath))
        check(result.optBoolean("ok")) {
            "$label: " + result.optString("error", "MNN model inspection failed")
        }
        return result.put("model", label)
    }

    private fun downloadVerified(name: String, destination: File, expectedSha: String) {
        if (destination.isFile && sha256(destination) == expectedSha) return
        destination.parentFile?.mkdirs()
        val temporary = File(destination.parentFile, "$name.download")
        temporary.delete()
        val connection = (URL(REPOSITORY + name + "?download=true").openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 120000
            instanceFollowRedirects = true
            requestMethod = "GET"
        }
        try {
            connection.connect()
            check(connection.responseCode in 200..299) {
                "Descarga MNN HTTP ${connection.responseCode}: $name"
            }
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
            check(actual == expectedSha) { "SHA-256 incorrecto para $name" }
            check(temporary.renameTo(destination)) { "No se pudo guardar $name" }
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
