package com.sebinis2011.chaldeatranslator.translation

/**
 * Deterministic terminology enforcement around the (unreliable) 1.8B model.
 *
 * The model receives "Terminología obligatoria" rules but still writes things
 * like "servientes", "bardo" for 宝具 or "MASTER". Two cheap, testable passes
 * make the canonical forms stick:
 *  - [protect] swaps Japanese terms/names for their canonical Latin form in the
 *    *source* before translation, so the model copies them instead of guessing;
 *  - [enforce] repairs the output: case, known Spanish mistranslations and any
 *    Japanese term the model left untouched.
 */
object TermEnforcer {
    /** Japanese forms missing from the shipped glossary sources. */
    private val extraJaSources: Map<String, List<String>> = mapOf(
        "servant" to listOf("サーヴァント"),
        "master" to listOf("マスター"),
    )

    /** Known Spanish renderings of terms that must stay in English. */
    private val spanishVariants: Map<String, List<Variant>> = mapOf(
        "servant" to listOf(
            Variant("servidores", plural = true), Variant("servientes", plural = true),
            Variant("siervos", plural = true), Variant("siervas", plural = true),
            Variant("servidor"), Variant("sirviente"), Variant("siervo"), Variant("sierva"),
        ),
        "master" to listOf(
            Variant("maestros", plural = true), Variant("maestro"), Variant("maestra"),
        ),
        "noble_phantasm" to listOf(
            Variant("fantasmas nobles", plural = true), Variant("nobles fantasmas", plural = true),
            Variant("noble fantasma"), Variant("fantasma noble"),
        ),
    )

    private val RECORD_SUFFIX = Regex("""\s*[(（][^()（）]*[)）]$""")

    private data class Variant(val text: String, val plural: Boolean = false)

    /**
     * Stable Japanese constructions that the small model repeatedly mistranslates.
     * These phrases are translated before token-level glossary replacements.
     */
    private val phraseReplacements = listOf(
        "カルデアのマスター" to "Master de Chaldea",
        "宝具を解放する" to "uses their Noble Phantasm",
    )

    private fun jaSources(term: GlossaryTerm): List<String> =
        (term.source + extraJaSources[term.id].orEmpty()).filter { s -> s.any { it.code > 127 } }

    private fun isLatinTarget(term: GlossaryTerm): Boolean =
        term.target.isNotBlank() && term.target.all { it.code < 128 } &&
            term.source.any { it.equals(term.target, ignoreCase = true) }

    private fun enforced(glossary: GlossaryDocument): List<GlossaryTerm> =
        glossary.terms.filter { (it.mode == "fixed" || it.mode == "preserve") && isLatinTarget(it) }

    private fun isKatakana(c: Char?): Boolean = c != null && c.code in 0x30A0..0x30FF

    /** Replaces [ja] by [replacement] unless katakana is glued to either side. */
    private fun replaceStandalone(text: String, ja: String, replacement: String): String {
        if (ja.isBlank() || !text.contains(ja)) return text
        val out = StringBuilder()
        var from = 0
        while (true) {
            val at = text.indexOf(ja, from)
            if (at < 0) break
            val before = text.getOrNull(at - 1)
            val after = text.getOrNull(at + ja.length)
            out.append(text, from, at)
            if (isKatakana(before) || isKatakana(after)) {
                out.append(ja)
            } else {
                if (before != null && !before.isWhitespace()) out.append(' ')
                out.append(replacement)
                if (after != null && !after.isWhitespace() && after.isLetterOrDigit()) out.append(' ')
            }
            from = at + ja.length
        }
        out.append(text, from, text.length)
        return out.toString()
    }

    /** Pre-translation: Japanese terms and Atlas names -> canonical Latin form. */
    fun protect(text: String, glossary: GlossaryDocument, atlasMatches: List<AtlasNameMatch>): String {
        val swaps = mutableListOf<Pair<String, String>>()
        atlasMatches
            .filter { it.entry.type == "servant" }
            .forEach { match ->
                val ja = match.entry.ja
                // "(Caster)" separates Atlas records; it is not part of the spoken name.
                if (!ja.isNullOrBlank()) swaps += ja to match.display.replace(RECORD_SUFFIX, "")
            }
        // 騎乗 also means plain "mounting"; leave it to the model.
        enforced(glossary).filterNot { it.id == "riding_skill" }.forEach { term ->
            jaSources(term).forEach { swaps += it to term.target }
        }
        var result = text
        phraseReplacements.sortedByDescending { it.first.length }.forEach { (ja, replacement) ->
            result = replaceStandalone(result, ja, replacement)
        }
        swaps.sortedByDescending { it.first.length }.forEach { (ja, replacement) ->
            result = replaceStandalone(result, ja, replacement)
        }
        return result
    }

    /** Post-translation repair of the model output. */
    fun enforce(output: String, source: String, glossary: GlossaryDocument): String {
        var result = output
        enforced(glossary).forEach { term ->
            val present = term.source.any { containsLoose(source, it) } ||
                extraJaSources[term.id].orEmpty().any { source.contains(it) }
            if (!present) return@forEach
            val target = term.target
            val exact = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(target)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            // 1. Case: "MASTER" / "master" -> "Master".
            result = exact.replace(result) { target }
            // 2. Known Spanish renderings, only when the canonical form is missing.
            spanishVariants[term.id]?.let { variants ->
                if (!result.contains(target, ignoreCase = true)) {
                    variants.forEach { v ->
                        val pattern = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(v.text)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
                        result = pattern.replace(result) { if (v.plural) target + "s" else target }
                    }
                }
            }
            // 3. Japanese left untouched by the model.
            jaSources(term).forEach { ja -> result = replaceStandalone(result, ja, target) }
        }
        return result
    }

    private fun containsLoose(text: String, term: String): Boolean = text.contains(term, ignoreCase = true)
}
