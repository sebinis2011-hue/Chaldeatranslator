package com.sebinis2011.chaldeatranslator.translation

data class ModelId(val value: String) {
    companion object {
        val INDEX_TRANSLATE_2B = ModelId("index_translate_2b")
        val HY_MT3_1_8B = ModelId("hymt3_1_8b")
        val PLAMO3_0_8B = ModelId("plamo3_0_8b")
        val PLAMO3_2B = ModelId("plamo3_2b")
    }
}

enum class TranslationModelRole { EXISTING, FAST, MAIN, QUALITY }

data class PromptRequest(val prompt: String, val maxTokens: Int = 512)

fun interface TranslationPromptAdapter {
    fun build(input: TranslationInput, glossary: List<GlossaryTerm>): PromptRequest
}

data class TranslationModelSpec(
    val id: ModelId,
    val displayName: String,
    val fileName: String,
    val role: TranslationModelRole,
    val repositoryUrl: String,
    val licenseName: String,
    val licenseUrl: String,
    val quantization: String,
    val adapter: TranslationPromptAdapter,
    val requiresGuardianConsent: Boolean = false,
    val supportsAssistantReview: Boolean = false
)

object TranslationModelCatalog {
    val all: List<TranslationModelSpec> = listOf(
        TranslationModelSpec(
            id = ModelId.INDEX_TRANSLATE_2B,
            displayName = "Index-Translate 2B",
            fileName = "index-translate-2b.gguf",
            role = TranslationModelRole.EXISTING,
            repositoryUrl = "https://huggingface.co/IndexTeam/Index-Translate-2B-GGUF",
            licenseName = "Apache-2.0",
            licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
            quantization = "Q4_K_M",
            adapter = TranslationPromptAdapter { input, glossary ->
                PromptRequest(
                    TranslationCore.buildPrompt(
                        text = input.text,
                        glossary = GlossaryDocument(terms = glossary),
                        profile = input.profile,
                        context = input.context,
                        character = input.character,
                        forcedGlossaryTermIds = input.eventProfile?.glossaryTermIds.orEmpty()
                    ),
                    input.maxTokens.coerceIn(128, 768)
                )
            },
            supportsAssistantReview = true
        ),
        TranslationModelSpec(
            id = ModelId.HY_MT3_1_8B,
            displayName = "Tencent Hy-MT3 1.8B",
            fileName = "hy-mt3-1.8b.gguf",
            role = TranslationModelRole.MAIN,
            repositoryUrl = "https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF",
            licenseName = "Apache-2.0",
            licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
            quantization = "Q4_K_M",
            adapter = HyMt3PromptAdapter
        ),
        TranslationModelSpec(
            id = ModelId.PLAMO3_0_8B,
            displayName = "PLaMo 3 Translate 0.8B",
            fileName = "plamo-3-translate-0.8b.gguf",
            role = TranslationModelRole.FAST,
            repositoryUrl = "https://huggingface.co/pfnet/plamo-3-translate-0.8b-GGUF",
            licenseName = "PLaMo Community License",
            licenseUrl = "https://plamo.preferredai.jp/info/plamo-community-license-en",
            quantization = "Q4_0 (recomendado para móviles)",
            adapter = Plamo3PromptAdapter,
            requiresGuardianConsent = true
        ),
        TranslationModelSpec(
            id = ModelId.PLAMO3_2B,
            displayName = "PLaMo 3 Translate 2B",
            fileName = "plamo-3-translate-2b.gguf",
            role = TranslationModelRole.QUALITY,
            repositoryUrl = "https://huggingface.co/pfnet/plamo-3-translate-2b-GGUF",
            licenseName = "PLaMo Community License",
            licenseUrl = "https://plamo.preferredai.jp/info/plamo-community-license-en",
            quantization = "Q4_0",
            adapter = Plamo3PromptAdapter,
            requiresGuardianConsent = true
        )
    )

    fun get(id: ModelId): TranslationModelSpec =
        all.firstOrNull { it.id == id } ?: error("Modelo no registrado: ${id.value}")

    fun parse(id: String?): ModelId =
        all.firstOrNull { it.id.value == id }?.id ?: ModelId.INDEX_TRANSLATE_2B
}

private object HyMt3PromptAdapter : TranslationPromptAdapter {
    override fun build(input: TranslationInput, glossary: List<GlossaryTerm>): PromptRequest {
        val relevantTerms = glossary.filter { term ->
            term.source.any { source -> input.text.contains(source) } ||
                term.id in input.eventProfile?.glossaryTermIds.orEmpty()
        }
        val prompt = buildString {
            if (!input.context.isNullOrBlank()) {
                appendLine("Background Information:")
                appendLine(input.context)
                appendLine()
            }
            if (relevantTerms.isNotEmpty()) {
                appendLine("Reference the following translations:")
                relevantTerms.forEach { term ->
                    term.source.forEach { source -> appendLine("$source translates to ${term.target}") }
                }
                appendLine()
            }
            appendLine("Translate the following text into Spanish.")
            appendLine("Note that you should only output the translated result without any additional explanation:")
            append(input.text)
        }
        return PromptRequest(prompt, input.maxTokens.coerceIn(128, 768))
    }
}

private object Plamo3PromptAdapter : TranslationPromptAdapter {
    override fun build(input: TranslationInput, glossary: List<GlossaryTerm>): PromptRequest {
        val relevantTerms = glossary.filter { term ->
            term.source.any { source -> input.text.contains(source) } ||
                term.id in input.eventProfile?.glossaryTermIds.orEmpty()
        }
        val prompt = buildString {
            append("<|plamo:tag|>dataset<|plamo:msg|>translation")
            input.context?.takeIf { it.isNotBlank() }?.let {
                append("<|plamo:tag|>context<|plamo:msg|>")
                append(it)
            }
            if (relevantTerms.isNotEmpty()) {
                append("<|plamo:tag|>glossary")
                relevantTerms.forEach { term ->
                    term.source.filter { source ->
                        input.text.contains(source) || term.id in input.eventProfile?.glossaryTermIds.orEmpty()
                    }.forEach { source ->
                        append("<|plamo:index|>")
                        append(source)
                        append("<|plamo:item|>")
                        append(term.target)
                    }
                }
            }
            append("<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>")
            append(input.text)
            append("<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>es<|plamo:msg|>")
        }
        return PromptRequest(prompt, input.maxTokens.coerceIn(128, 768))
    }
}
