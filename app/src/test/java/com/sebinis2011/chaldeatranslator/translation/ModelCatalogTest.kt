package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    @Test fun exposesAtLeastOneProfile() {
        assertTrue(ModelCatalog.profiles.isNotEmpty())
    }

    @Test fun profileIdsAndFileNamesAreUnique() {
        assertEquals(
            ModelCatalog.profiles.size,
            ModelCatalog.profiles.map { it.id }.toSet().size
        )
        assertEquals(
            ModelCatalog.profiles.size,
            ModelCatalog.profiles.map { it.fileName }.toSet().size
        )
    }

    @Test fun lowMemoryExperimentalModelIsAvailableButNotRecommended() {
        val profile = ModelCatalog.byId("qwen2.5-0.5b-q4")
        assertEquals("qwen2.5-0.5b-instruct-q4_0.gguf", profile.fileName)
        assertFalse(profile.recommended)
        assertTrue(profile.note.contains("experimental") || profile.displayName.contains("experimental"))
    }

    @Test fun lowMemoryDevicesSelectTheCompactExperimentalProfile() {
        assertEquals("qwen2.5-0.5b-q4", ModelCatalog.defaultIdForLowMemory(true))
        assertEquals(ModelCatalog.defaultId, ModelCatalog.defaultIdForLowMemory(false))
    }

    @Test fun translationModelsUseTheirOwnChatTemplate() {
        // Hy-MT3 aplica su plantilla con --jinja e Index-Translate es instruct,
        // así que ambos deben activar la plantilla declarada por el GGUF.
        assertTrue(ModelCatalog.requiresChatTemplate("qwen2.5-0.5b-instruct-q4_0.gguf"))
        assertTrue(ModelCatalog.requiresChatTemplate("custom-instruct-model.gguf"))
        assertTrue(ModelCatalog.requiresChatTemplate("hy-mt3-1.8b.gguf"))
        assertTrue(ModelCatalog.requiresChatTemplate("index-translate-2b.gguf"))
    }

    @Test fun defaultIsRecommendedProfile() {
        val default = ModelCatalog.byId(ModelCatalog.defaultId)
        assertTrue(default.recommended)
    }

    @Test fun unknownIdFallsBackToDefault() {
        assertEquals(ModelCatalog.defaultId, ModelCatalog.byId("does-not-exist").id)
        assertEquals(ModelCatalog.defaultId, ModelCatalog.byId(null).id)
    }

    @Test fun knownIdIsResolvedExactly() {
        ModelCatalog.profiles.forEach { profile ->
            assertEquals(profile, ModelCatalog.byId(profile.id))
        }
    }

    @Test fun everyProfileDeclaresAFileAndNote() {
        ModelCatalog.profiles.forEach { profile ->
            assertTrue(profile.fileName.endsWith(".gguf"))
            assertTrue(profile.note.isNotBlank())
        }
    }

    @Test fun onlyHealthyModelIsRecommended() {
        val recommended = ModelCatalog.profiles.filter { it.recommended }
        assertEquals(1, recommended.size)
        assertFalse(recommended.first().note.isBlank())
    }
}
