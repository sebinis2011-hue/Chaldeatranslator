package com.sebinis2011.chaldeatranslator.translation

import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the glossary data the APK actually ships: the curated aggregate and
 * the generated Atlas Academy name database must be present in assets and
 * identical to their repository sources (glossary/README.md).
 */
class GlossaryAssetsTest {

    private fun repoFile(path: String): File {
        val candidates = listOf(File(path), File("app/$path"), File("../$path"))
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("No se encontró $path desde ${File(".").absolutePath}")
    }

    @Test
    fun `bundled curated glossary matches the aggregated source`() {
        val source = repoFile("glossary/fate.json")
        val asset = repoFile("app/src/main/assets/glossary/fate.json")

        assertEquals(source.readText(Charsets.UTF_8), asset.readText(Charsets.UTF_8))
    }

    @Test
    fun `bundled atlas names asset decodes and matches the module file`() {
        val module = repoFile("glossary/modules/fgo_atlas_academy.json")
        val asset = repoFile("app/src/main/assets/glossary/atlas_names.json")

        assertEquals(module.readText(Charsets.UTF_8), asset.readText(Charsets.UTF_8))

        val parser = Json { ignoreUnknownKeys = true }
        val document = parser.decodeFromString<AtlasNamesDocument>(asset.readText(Charsets.UTF_8))
        assertTrue("La base Atlas debe traer miles de nombres", document.entries.size > 5000)

        val index = AtlasNamesIndex.from(document.entries)
        assertTrue(index.find("Mash Kyrielight", limit = 50).any { it.display == "Mash Kyrielight" })
        assertTrue(index.find("Singularity F", limit = 50).any { it.display == "Singularity F" })
    }
}
