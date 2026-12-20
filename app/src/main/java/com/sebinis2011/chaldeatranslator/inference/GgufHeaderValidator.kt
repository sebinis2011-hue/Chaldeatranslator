package com.sebinis2011.chaldeatranslator.inference

import java.io.File

/** Validates the GGUF magic and supported container version before replacing a saved model. */
object GgufHeaderValidator {
    fun validate(file: File) {
        require(file.isFile && file.length() >= HEADER_SIZE) {
            "El archivo GGUF está vacío o incompleto."
        }
        val header = ByteArray(HEADER_SIZE)
        file.inputStream().buffered().use { input ->
            var offset = 0
            while (offset < header.size) {
                val count = input.read(header, offset, header.size - offset)
                if (count < 0) break
                offset += count
            }
            require(offset == header.size) { "La cabecera GGUF está incompleta." }
        }

        val magic = header.copyOfRange(0, 4).toString(Charsets.US_ASCII)
        val version = (header[4].toInt() and 0xff) or
            ((header[5].toInt() and 0xff) shl 8) or
            ((header[6].toInt() and 0xff) shl 16) or
            ((header[7].toInt() and 0xff) shl 24)
        require(magic == "GGUF" && version in MIN_VERSION..MAX_VERSION) {
            "El archivo no tiene una cabecera GGUF reconocida."
        }
    }

    private const val HEADER_SIZE = 8
    private const val MIN_VERSION = 1
    private const val MAX_VERSION = 3
}
