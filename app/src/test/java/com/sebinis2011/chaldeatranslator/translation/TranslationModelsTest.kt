package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationModelsTest {
    @Test fun catalogContainsFourDistinctLocalModels() {
        assertEquals(
            listOf("index_translate_2b", "hymt3_1_8b", "plamo3_0_8b", "plamo3_2b"),
            TranslationModelCatalog.all.map { it.id.value }
        )
        assertEquals(4, TranslationModelCatalog.all.map { it.fileName }.toSet().size)
    }

    @Test fun catalogSeparatesLicensesAndModelRoles() {
        assertEquals("Apache-2.0", TranslationModelCatalog.get(ModelId.HY_MT3_1_8B).licenseName)
        assertEquals("PLaMo Community License", TranslationModelCatalog.get(ModelId.PLAMO3_0_8B).licenseName)
        assertEquals(TranslationModelRole.FAST, TranslationModelCatalog.get(ModelId.PLAMO3_0_8B).role)
        assertEquals(TranslationModelRole.MAIN, TranslationModelCatalog.get(ModelId.HY_MT3_1_8B).role)
        assertEquals(TranslationModelRole.QUALITY, TranslationModelCatalog.get(ModelId.PLAMO3_2B).role)
    }

    @Test fun hyMt3AdapterUsesOfficialSpanishTranslationInstructionAndContext() {
        val spec = TranslationModelCatalog.get(ModelId.HY_MT3_1_8B)
        val request = spec.adapter.build(
            TranslationInput(text = "マーリンだ。", context = "Merlin is speaking."),
            emptyList()
        )
        assertTrue(request.prompt.contains("Translate the following text into Spanish"))
        assertTrue(request.prompt.contains("Merlin is speaking."))
        assertTrue(request.prompt.contains("マーリンだ。"))
        assertFalse(request.prompt.contains("<|plamo:tag|>"))
    }

    @Test fun plamoAdapterBuildsPfml3WithContextGlossaryAndSpanishTarget() {
        val spec = TranslationModelCatalog.get(ModelId.PLAMO3_0_8B)
        val request = spec.adapter.build(
            TranslationInput(text = "マーリンが来た。", context = "Merlin is the speaker."),
            listOf(GlossaryTerm("merlin", listOf("マーリン"), "Merlin", "fixed"))
        )
        assertTrue(request.prompt.startsWith("<|plamo:tag|>dataset<|plamo:msg|>translation"))
        assertTrue(request.prompt.contains("<|plamo:tag|>context<|plamo:msg|>Merlin is the speaker."))
        assertTrue(request.prompt.contains("<|plamo:tag|>glossary<|plamo:index|>マーリン<|plamo:item|>Merlin"))
        assertTrue(request.prompt.contains("<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>マーリンが来た。"))
        assertTrue(request.prompt.endsWith("<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>es<|plamo:msg|>"))
    }

    @Test fun plamoAdapterDoesNotAddLeadingOrTrailingWhitespace() {
        val request = TranslationModelCatalog.get(ModelId.PLAMO3_2B).adapter.build(
            TranslationInput(text = "こんにちは"),
            emptyList()
        )
        assertEquals(request.prompt.trim(), request.prompt)
    }
}
