package com.sebinis2011.chaldeatranslator.translation

/**
 * Removes model-control and reasoning sections before text reaches the FGO overlay.
 * Reasoning blocks are discarded in full, not merely their visible delimiters.
 */
internal object TranslationOutputSanitizer {
    private val completeReasoningBlock = Regex(
        """<(think|analysis|reasoning)>.*?</\\1>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val unclosedReasoningBlock = Regex(
        """<(think|analysis|reasoning)>.*$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val orphanClosingTag = Regex(
        """</(think|analysis|reasoning)>""",
        RegexOption.IGNORE_CASE
    )
    private val controlToken = Regex("""<\\|[a-zA-Z0-9_:.-]+\\|>""")

    fun clean(raw: String): String {
        var text = raw
        text = completeReasoningBlock.replace(text, " ")
        text = unclosedReasoningBlock.replace(text, " ")
        text = orphanClosingTag.replace(text, " ")
        text = controlToken.replace(text, " ")
        return text
            .replace(Regex("""[ \\t]+"""), " ")
            .replace(Regex(""" *\\n *"""), "\\n")
            .trim()
    }
}
