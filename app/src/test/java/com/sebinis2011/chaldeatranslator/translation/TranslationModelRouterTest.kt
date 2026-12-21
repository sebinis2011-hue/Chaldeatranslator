package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranslationModelRouterTest {
    private val models = listOf(
        TranslationModelDescriptor("fast", "Fast", TranslationTier.FAST, verifiedOnDevice = true),
        TranslationModelDescriptor("balanced", "Balanced", TranslationTier.BALANCED, verifiedOnDevice = true),
        TranslationModelDescriptor("story", "Narrative", TranslationTier.NARRATIVE, verifiedOnDevice = true),
        TranslationModelDescriptor("review", "Reviewer", TranslationTier.REVIEW, verifiedOnDevice = true),
        TranslationModelDescriptor("unverified", "Unverified", TranslationTier.NARRATIVE),
    )

    @Test fun shortDialogueUsesFastModelAndSkipsReview() {
        val route = TranslationModelRouter(models).route(TranslationFeatures(sourceLength = 28))
        assertEquals("fast", route.primaryModelId)
        assertNull(route.reviewerModelId)
    }

    @Test fun narrativeUsesNarrativeModel() {
        val route = TranslationModelRouter(models).route(
            TranslationFeatures(sourceLength = 180, hasMultipleSentences = true)
        )
        assertEquals("story", route.primaryModelId)
        assertNull(route.reviewerModelId)
    }

    @Test fun ambiguousOrOcrWarningRequestsSequentialReviewer() {
        val route = TranslationModelRouter(models).route(
            TranslationFeatures(sourceLength = 35, hasAmbiguousTerms = true)
        )
        assertEquals("fast", route.primaryModelId)
        assertEquals("review", route.reviewerModelId)
    }

    @Test fun unverifiedModelsAreExcludedByDefault() {
        val route = TranslationModelRouter(models).route(
            TranslationFeatures(sourceLength = 180)
        )
        assertEquals("story", route.primaryModelId)
    }

    @Test(expected = IllegalArgumentException::class)
    fun noVerifiedModelsFailsClearly() {
        TranslationModelRouter(
            listOf(TranslationModelDescriptor("pending", "Pending", TranslationTier.FAST))
        ).route(TranslationFeatures(sourceLength = 10))
    }
}
