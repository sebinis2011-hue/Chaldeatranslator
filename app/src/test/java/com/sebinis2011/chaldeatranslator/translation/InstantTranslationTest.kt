package com.sebinis2011.chaldeatranslator.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstantTranslationTest {
    private val glossary = GlossaryDocument(
        terms = listOf(
            GlossaryTerm(id = "mash", category = "servants", source = listOf("マシュ", "Mash"), target = "Mash", mode = "preserve"),
        ),
    )

    private fun instant(text: String) = InstantTranslator.translate(text, glossary, null)

    @Test
    fun knownNamesAndButtonsNeedNoModel() {
        assertEquals("Mash", instant("マシュ"))
        assertEquals("Cerrar", instant("閉じる"))
        assertEquals("Mash\nAnuncio", instant("マシュ\nアナウンス"))
    }

    @Test
    fun sentencesStillGoToTheModel() {
        assertNull(instant("マシュ、行きましょう。"))
        assertNull(instant("閉じる\n今日はいい天気ですね。"))
    }

    @Test
    fun wrappedSentencesAreJoinedButNamesStayApart() {
        assertEquals("人理継続保障機関カルデアへようこそ。", TranslationCore.joinWrappedLines("人理継続保障機関カルデア\nへようこそ。"))
        assertEquals("マシュ\n先輩、起きてください。", TranslationCore.joinWrappedLines("マシュ\n先輩、起きてください。"))
        assertEquals("You must use your Command Spell now", TranslationCore.joinWrappedLines("You must use your Command\nSpell now"))
    }

    @Test
    fun restoresUnambiguousAccents() {
        assertEquals("También así, después del día.", TranslationCore.tidySpanish("Tambien asi, despues del dia."))
        assertEquals("Esta si es mas.", TranslationCore.tidySpanish("Esta si es mas."))
    }
}
