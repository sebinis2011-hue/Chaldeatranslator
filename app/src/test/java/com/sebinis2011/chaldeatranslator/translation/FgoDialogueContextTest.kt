package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FgoDialogueContextTest {
    @Test fun preservesSceneOrderAndKeepsAllFragmentsInContext() {
        val context = FgoDialogueContextBuilder.build(listOf("アルテラ", "あれだけ多くの仲間たちを率いておきながら、", "誰一人として、私の記憶にはない、なんて。"))
        assertTrue(context.prompt.indexOf("アルテラ") < context.prompt.indexOf("あれだけ"))
        assertTrue(context.prompt.indexOf("あれだけ") < context.prompt.indexOf("誰一人"))
        assertEquals(3, context.segmentCount)
        assertTrue(context.isMultiLine)
    }

    @Test fun ignoresEmptyOcrFragments() {
        val context = FgoDialogueContextBuilder.build(listOf("", "  ", "そう、私はマーリン。"))
        assertEquals(1, context.segmentCount)
        assertTrue(context.prompt.contains("そう、私はマーリン。"))
    }

    @Test fun routesMultiFragmentDialogueThroughSceneContext() {
        val context = FgoDialogueContextBuilder.build(listOf("前の文", "次の文"))
        assertEquals(TranslationRoute.SCENE_CONTEXT, FgoTranslationRouter.route("次の文", context))
    }

    @Test fun routesShortStandaloneLineThroughFastPath() {
        val context = FgoDialogueContextBuilder.build(listOf("はい。"))
        assertEquals(TranslationRoute.FAST, FgoTranslationRouter.route("はい。", context))
    }
}
