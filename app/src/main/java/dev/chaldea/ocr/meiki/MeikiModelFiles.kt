package dev.chaldea.ocr.meiki

import java.io.File
import java.security.MessageDigest

/**
 * App-private MeikiOCR model directory.
 *
 * Expected layout:
 * - `det.onnx`  – `meiki.text.detect.v0.1.960x544.onnx` (text-line detection)
 * - `rec.onnx`  – `meiki.text.rec.v0.960x32.onnx` (horizontal recognition)
 * - `vrec.onnx` – `meiki.text.rec.v0.vertical.32x480.onnx` (vertical recognition)
 *
 * All three are ONNX Runtime models published by the MeikiOCR project
 * (https://github.com/rtr46/meikiocr). The ONNX weights are distributed under
 * LGPL-3.0; see THIRD_PARTY_NOTICES.md.
 */
data class MeikiModelFiles(
    val directory: File,
    val expectedSha256: Map<String, String> = emptyMap(),
) {
    fun validate() {
        require(directory.isDirectory) { "MeikiOCR model directory does not exist." }
        FILES.forEach { relative ->
            val file = File(directory, relative)
            require(file.isFile && file.length() > 0L) { "Missing or empty MeikiOCR file: $relative" }
            expectedSha256[relative]?.let { expected ->
                require(expected.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid SHA-256 for $relative." }
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                require(actual.equals(expected, ignoreCase = true)) { "SHA-256 mismatch for $relative." }
            }
        }
    }

    companion object {
        val FILES = listOf("det.onnx", "rec.onnx", "vrec.onnx")
    }
}
