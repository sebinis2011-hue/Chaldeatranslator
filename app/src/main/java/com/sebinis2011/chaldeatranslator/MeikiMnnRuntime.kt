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
 * First-stage Meiki MNN integration: fetch pinned community-converted weights,
 * verify their digests, then ask the native MNN runtime to load each graph and
 * report its tensor contract. This is a model/runtime smoke test, not OCR yet.
 */
object MeikiMnnRuntime {
    private const val REPOSITORY = "https://huggingface.co/JEMUAI/meikiocr-mnn/resolve/main/"
    private const val DETECTOR_SHA = "bbb8356a971d18289bbb4232e7dd682c5a746efd3165468e08b084eaac630a73"
    private const val READER_SHA = "47a949588f3b1284679f0a3fa474f8913351994dba30a1995dc87b3880e98a16"

    init {
        System.loadLibrary("chaldea-llama")
    }

    private external fun nativeInspectModel(modelPath: String): String

    suspend fun inspectPinnedModels(context: Context): String = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "ocr/meiki-mnn-3.6.2")
        val detector = File(root, "detector.fp16.mnn")
        val reader = File(root, "reader.fp16.mnn")

        downloadVerified("detector.fp16.mnn", detector, DETECTOR_SHA)
        downloadVerified("reader.fp16.mnn", reader, READER_SHA)

        val detectorResult = inspectOne("detector", detector)
        val readerResult = inspectOne("horizontal_reader", reader)
        JSONObject()
            .put("ok", true)
            .put("runtime", "MNN 3.6.2")
            .put("note", "Model loading and tensor inspection only; no image inference yet.")
            .put("detector", detectorResult)
            .put("horizontal_reader", readerResult)
            .toString(2)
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
