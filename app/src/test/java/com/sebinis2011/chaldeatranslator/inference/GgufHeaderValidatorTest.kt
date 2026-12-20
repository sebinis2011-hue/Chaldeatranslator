package com.sebinis2011.chaldeatranslator.inference

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class GgufHeaderValidatorTest {
    @Test fun acceptsKnownGgufHeader() {
        val file = File.createTempFile("chaldea-model", ".gguf")
        try {
            file.writeBytes(byteArrayOf(
                'G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(),
                3, 0, 0, 0
            ))
            GgufHeaderValidator.validate(file)
            assertTrue(file.length() == 8L)
        } finally {
            file.delete()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonGgufFile() {
        val file = File.createTempFile("chaldea-model", ".gguf")
        try {
            file.writeBytes(byteArrayOf(0, 1, 2, 3, 3, 0, 0, 0))
            GgufHeaderValidator.validate(file)
        } finally {
            file.delete()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedContainerVersion() {
        val file = File.createTempFile("chaldea-model", ".gguf")
        try {
            file.writeBytes(byteArrayOf(
                'G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(),
                9, 0, 0, 0
            ))
            GgufHeaderValidator.validate(file)
        } finally {
            file.delete()
        }
    }
}
