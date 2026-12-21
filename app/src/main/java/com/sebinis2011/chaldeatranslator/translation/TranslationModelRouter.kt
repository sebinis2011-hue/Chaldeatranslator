package com.sebinis2011.chaldeatranslator.translation

/**
 * Model selection policy for the on-device translation pipeline.
 *
 * This class never loads a model. The application supplies only backends whose
 * model files have been found and validated. Selection is deterministic and
 * keeps inference sequential so a phone does not need several GGUF models in RAM.
 */
enum class TranslationTier { FAST, BALANCED, NARRATIVE, REVIEW }

data class TranslationModelDescriptor(
    val id: String,
    val displayName: String,
    val tier: TranslationTier,
    val supportsJapaneseToSpanish: Boolean = true,
    val supportsGlossary: Boolean = true,
    val supportsContext: Boolean = true,
    val verifiedOnDevice: Boolean = false,
    val enabled: Boolean = true,
) {
    init { require(id.isNotBlank()); require(displayName.isNotBlank()) }
}

data class TranslationFeatures(
    val sourceLength: Int,
    val hasMultipleSentences: Boolean = false,
    val hasAmbiguousTerms: Boolean = false,
    val hasNarrativeMarkers: Boolean = false,
    val ocrHadWarnings: Boolean = false,
) {
    init { require(sourceLength >= 0) }

    val needsNarrativeHandling: Boolean
        get() = sourceLength >= 100 || hasMultipleSentences ||
            hasAmbiguousTerms || hasNarrativeMarkers
}

data class TranslationRoutingPolicy(
    val preferFastForShortText: Boolean = true,
    val allowUnverifiedModels: Boolean = false,
    val reviewOnOcrWarnings: Boolean = true,
    val reviewOnAmbiguity: Boolean = true,
    val reviewLongNarrative: Boolean = false,
)

data class TranslationRoute(
    val primaryModelId: String,
    val reviewerModelId: String? = null,
    val reason: String,
)

/** Chooses one primary model and, only when justified, one sequential reviewer. */
class TranslationModelRouter(
    private val models: List<TranslationModelDescriptor>,
    private val policy: TranslationRoutingPolicy = TranslationRoutingPolicy(),
) {
    fun route(features: TranslationFeatures): TranslationRoute {
        val available = models.filter {
            it.enabled && it.supportsJapaneseToSpanish &&
                (it.verifiedOnDevice || policy.allowUnverifiedModels)
        }
        require(available.isNotEmpty()) {
            "No hay modelos japonés-español habilitados y verificados en el dispositivo."
        }

        val preferredTier = when {
            features.needsNarrativeHandling -> TranslationTier.NARRATIVE
            policy.preferFastForShortText -> TranslationTier.FAST
            else -> TranslationTier.BALANCED
        }
        val primary = available.firstOrNull { it.tier == preferredTier }
            ?: available.firstOrNull { it.tier == TranslationTier.BALANCED }
            ?: available.firstOrNull { it.tier == TranslationTier.FAST }
            ?: available.first()

        val shouldReview = (policy.reviewOnOcrWarnings && features.ocrHadWarnings) ||
            (policy.reviewOnAmbiguity && features.hasAmbiguousTerms) ||
            (policy.reviewLongNarrative && features.needsNarrativeHandling)

        val reviewer = if (shouldReview) {
            available.firstOrNull {
                it.tier == TranslationTier.REVIEW && it.id != primary.id
            }?.id
        } else null

        val reason = when {
            primary.tier == TranslationTier.NARRATIVE -> "Diálogo largo o narrativamente complejo."
            primary.tier == TranslationTier.FAST -> "Texto corto: se prioriza la latencia."
            else -> "Modelo equilibrado disponible; no hay un especialista verificado para este caso."
        }
        return TranslationRoute(primary.id, reviewer, reason)
    }
}
