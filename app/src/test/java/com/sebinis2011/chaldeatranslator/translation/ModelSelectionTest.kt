package com.sebinis2011.chaldeatranslator.translation

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelSelectionTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun writeModel(dir: File, name: String, bytes: Int = 64): File {
        val file = File(dir, name)
        file.writeBytes(ByteArray(bytes))
        return file
    }

    @Test fun selectedProfileFileWins() {
        val modelsDir = temporaryFolder.newFolder("models")
        val expected = writeModel(modelsDir, "hy-mt3-1.8b.gguf")
        writeModel(modelsDir, "index-translate-2b.gguf")
        // A stale saved path that points somewhere else must not take over.
        val stalePath = writeModel(temporaryFolder.newFolder("other"), "stale.gguf").absolutePath

        val resolved = ModelSelection.resolveModelFile(
            modelsDir = modelsDir,
            selectedId = "hy-mt3-1.8b",
            savedPath = stalePath
        )

        assertEquals(expected.absolutePath, resolved.absolutePath)
    }

    @Test fun savedPathIsUsedWhenCatalogFileIsMissing() {
        val modelsDir = temporaryFolder.newFolder("models")
        val saved = writeModel(temporaryFolder.newFolder("custom"), "custom-model.gguf")

        val resolved = ModelSelection.resolveModelFile(
            modelsDir = modelsDir,
            selectedId = "hy-mt3-1.8b",
            savedPath = saved.absolutePath
        )

        assertEquals(saved.absolutePath, resolved.absolutePath)
    }

    @Test fun legacyFileIsFallbackWhenNothingElseExists() {
        val modelsDir = temporaryFolder.newFolder("models")
        val legacy = writeModel(modelsDir, ModelSelection.LEGACY_FILE_NAME)

        val resolved = ModelSelection.resolveModelFile(
            modelsDir = modelsDir,
            selectedId = "hy-mt3-1.8b",
            savedPath = null
        )

        assertEquals(legacy.absolutePath, resolved.absolutePath)
    }

    @Test fun missingEverythingReturnsExpectedProfilePath() {
        val modelsDir = temporaryFolder.newFolder("models")

        val resolved = ModelSelection.resolveModelFile(
            modelsDir = modelsDir,
            selectedId = "hy-mt3-1.8b",
            savedPath = "/definitely/not/here.gguf"
        )

        assertEquals(
            File(modelsDir, "hy-mt3-1.8b.gguf").absolutePath,
            resolved.absolutePath
        )
        assertFalse(resolved.exists())
    }

    @Test fun emptySavedFileIsIgnored() {
        val modelsDir = temporaryFolder.newFolder("models")
        val empty = File(temporaryFolder.newFolder("empty"), "empty.gguf")
        empty.createNewFile()

        val resolved = ModelSelection.resolveModelFile(
            modelsDir = modelsDir,
            selectedId = "hy-mt3-1.8b",
            savedPath = empty.absolutePath
        )

        assertEquals(
            File(modelsDir, "hy-mt3-1.8b.gguf").absolutePath,
            resolved.absolutePath
        )
        assertFalse(Files.exists(resolved.toPath()))
    }
}
