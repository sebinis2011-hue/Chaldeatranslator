package com.sebinis2011.chaldeatranslator.translation

import kotlinx.serialization.Serializable

enum class ContentProfile(val instruction: String) {
    DIALOGUE("Traduce un diálogo entre personajes. Conserva personalidad, registro, ritmo, sarcasmo, ironía, humor e intención emocional."),
    NARRATION("Traduce una narración literaria. Conserva ambientación, ritmo e imágenes descriptivas; usa español natural y fluido."),
    THOUGHT("Traduce pensamientos internos. Conserva voz interior, emociones, dudas, contradicciones y subtexto."),
    ABILITY("Traduce habilidades, técnicas o Noble Phantasms. Respeta terminología, efectos, condiciones, límites y relaciones causales.")
}

@Serializable
data class GlossaryDocument(
    val metadata: GlossaryMetadata = GlossaryMetadata(),
    val rules: GlossaryRules = GlossaryRules(),
    val terms: List<GlossaryTerm> = emptyList()
)

@Serializable
data class GlossaryMetadata(
    val name: String = "",
    val version: String = "",
    val language: String = "es-419"
)

@Serializable
data class GlossaryRules(
    val preserve_fixed_terms: Boolean = true,
    val respect_context: Boolean = true,
    val do_not_replace_with_synonyms: Boolean = true
)

@Serializable
data class GlossaryTerm(
    val id: String,
    val source: List<String>,
    val target: String,
    val mode: String,
    val notes: String? = null,
    // Campos opcionales que comparte el glosario canónico (fate.json). Se
    // conservan para poder exportar/importar términos sin perder información.
    val category: String? = null,
    val confidence: String? = null,
    val scope: String? = null
)

data class ValidationResult(
    val valid: Boolean,
    val errors: List<String>,
    val warnings: List<String>
)

object TranslationCore {
    private val baseRules = listOf(
        "Traduce al español latino natural (es-419).",
        "Conserva exactamente el significado del texto original.",
        "No inventes acontecimientos, explicaciones ni información.",
        "No resumas, omitas ni repitas contenido.",
        "Respeta la personalidad y la voz individual de cada personaje.",
        "Conserva sarcasmo, ironía, humor y dobles sentidos.",
        "Adapta expresiones cuando la traducción literal resulte artificial.",
        "Escribe como una novela visual bien localizada: frases fluidas, con el orden natural del español y sin calcos del japonés.",
        "No alteres nombres propios, títulos ni relaciones entre personajes.",
        "Conserva saltos de línea y estructura.",
        "Si existe ambigüedad, no inventes una interpretación.",
        "Devuelve solamente la traducción, sin comentarios adicionales."
    )

    fun buildPrompt(
        text: String,
        glossary: GlossaryDocument,
        profile: ContentProfile = ContentProfile.DIALOGUE,
        context: String? = null,
        character: String? = null,
        forcedGlossaryTermIds: Set<String> = emptySet(),
        properNouns: List<String> = emptyList(),
        atlasReferences: List<String> = emptyList()
    ): String {
        require(text.isNotBlank()) { "El texto original está vacío." }
        val instructions = baseRules.toMutableList().apply {
            add(profile.instruction)
            if (glossary.rules.preserve_fixed_terms && glossary.rules.do_not_replace_with_synonyms) {
                add("No sustituyas los términos establecidos por sinónimos.")
            }
            // Stable, long blocks go first and the volatile per-line glossary
            // terms go last. Consecutive prompts then share a longer prefix, so
            // the native KV-cache reuse skips the prefill of the instructions
            // and the story context instead of only the base rules.
            add(
                "Convención de la comunidad FGO hispana (parche Proyecto Grand Order / Rayshift Translate): las " +
                    "formas japonesas e inglesas de referencia son alias de reconocimiento. Conserva en inglés los " +
                    "nombres propios y rótulos del juego (Servants, Craft Essences, Command/Mystic Codes, objetos, " +
                    "materiales, eventos, habilidades, Noble Phantasms, clases, rasgos, atributos y alineaciones) tal " +
                    "como aparecen en el cliente oficial. Traduce al español latinoamericano los rótulos de capítulos " +
                    "y arcos de la historia principal y los términos comunes ya establecidos del glosario (p. ej. " +
                    "Invocación, Ascensión, Puntos de amistad, Puntos de vínculo, Habilidades anexables, Interludio " +
                    "y los efectos de estado)."
            )
            context?.takeIf { it.isNotBlank() }?.let {
                add("Contexto narrativo de referencia: $it")
            }
            character?.takeIf { it.isNotBlank() }?.let {
                add("Personaje o voz principal: $it. Respeta su caracterización sin inventar rasgos.")
            }
            if (properNouns.isNotEmpty()) {
                add(
                    "Nombres propios de Servants de Fate/Grand Order: ${properNouns.joinToString(", ")}. " +
                        "Conserva exactamente estas formas; no los traduzcas ni los alteres."
                )
            }
            if (atlasReferences.isNotEmpty()) {
                add(
                    "Referencias bilingües de Atlas Academy (solo para identificar conceptos): " +
                        atlasReferences.joinToString(" | ") + "."
                )
            }
            glossary.terms.filter { term ->
                term.id in forcedGlossaryTermIds ||
                    term.source.any { containsTerm(text, it) }
            }.forEach { term ->
                when (term.mode) {
                    "fixed", "preserve" -> if (glossary.rules.preserve_fixed_terms) {
                        add("Terminología obligatoria: ${term.source.joinToString(", ")} = ${term.target}. Conserva exactamente la forma ${term.target}.")
                    }
                    "contextual" -> if (glossary.rules.respect_context) {
                        add("Término contextual: ${term.source.joinToString(", ")}. Utiliza ${term.target} como referencia y respeta el contexto.")
                    }
                }
                term.notes?.let { add("Nota terminológica: $it") }
            }
        }
        return buildString {
            // El bloque estable va primero (aprovecha la reutilización del
            // KV-cache y aporta estilo y terminología), el bloque volátil por
            // línea (glosario) va al final y el prompt cierra con el disparo
            // oficial en inglés seguido del texto original. Ese es exactamente
            // el formato con el que Hy-MT3 / Index-Translate fueron entrenados:
            //   Translate the following text into <idioma>. ...:
            //   <texto original>
            // Poner el texto justo detrás del disparo (y no tras una cabecera
            // en español y etiquetas XML) es lo que impide que un modelo
            // pequeño (<2B) repita la plantilla en lugar de traducir.
            appendLine("INSTRUCCIONES DE TRADUCCIÓN")
            instructions.forEach { appendLine("- $it") }
            appendLine()
            append(officialInstruction())
            appendLine()
            append(text)
        }
    }

    /**
     * Prompt corto para el modelo del teléfono: solo los términos presentes en la
     * línea y el disparo oficial. En CPU, leer las instrucciones largas cuesta
     * mucho más que escribir la traducción.
     */
    // OCR reads the game's long dash as several dash, chouon or "one" glyphs.
    private val LEADING_RULE = Regex("""^\s*[—―─－ー一-]{2,}""")
    private val LEADING_DASHES = Regex("""^\s*[—–―-]+\s*""")

    /** Keeps the "———" that opens FGO system announcements. */
    fun keepLeadingDashes(source: String, translated: String): String =
        if (!LEADING_RULE.containsMatchIn(source)) translated
        else "———" + translated.replaceFirst(LEADING_DASHES, "")

    private val MISSING_TILDE = Regex("""(?<![\p{L}])(\p{Ll}{2,}?)([cs])ion(?![\p{L}])""")
    private val SENTENCE = Regex("""[^.!?…\n]+[.!?…]*""")

    /**
     * Repairs what a small model drops in Spanish and what has only one right
     * form: the accent of -ción/-sión and the opening ¿ ¡.
     */
    fun tidySpanish(text: String): String {
        val accented = MISSING_TILDE.replace(text) { match ->
            val stem = match.groupValues[1]
            // "ss", "k" and "w" mark English names such as Passion Lip.
            if (stem.endsWith('s') || 'k' in stem || 'w' in stem) match.value
            else stem + match.groupValues[2] + "ión"
        }
        val words = UNACCENTED_WORD.replace(accented) { match ->
            val fixed = ACCENTED_WORDS.getValue(match.value.lowercase())
            when {
                match.value.all { it.isUpperCase() } -> fixed.uppercase()
                match.value.first().isUpperCase() -> fixed.replaceFirstChar { it.uppercase() }
                else -> fixed
            }
        }
        return SENTENCE.replace(words) { match ->
            val sentence = match.value
            val opening = when {
                sentence.endsWith('?') && '¿' !in sentence -> "¿"
                sentence.endsWith('!') && '¡' !in sentence -> "¡"
                else -> return@replace sentence
            }
            val start = sentence.indexOfFirst { it.isLetterOrDigit() }
            if (start < 0) sentence else sentence.substring(0, start) + opening + sentence.substring(start)
        }
    }

    /**
     * Only words whose unaccented spelling is not Spanish, so the repair cannot
     * change the meaning ("esta", "mas" or "si" are left alone).
     */
    private val ACCENTED_WORDS = listOf(
        "también", "además", "después", "aquí", "allí", "así", "todavía", "día", "días",
        "energía", "jamás", "quizás", "detrás", "atrás", "fácil", "difícil", "adiós",
        "corazón", "razón", "héroe", "héroes", "según", "ningún", "algún", "rápido", "último",
    ).associateBy { word ->
        word.replace('á', 'a').replace('é', 'e').replace('í', 'i').replace('ó', 'o').replace('ú', 'u')
    }

    private val UNACCENTED_WORD = Regex(
        "(?<![\\p{L}\\p{N}])(?:" + ACCENTED_WORDS.keys.joinToString("|") + ")(?![\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Glues back a sentence that the dialogue box wrapped. A short line (name
     * plate, button) or one that already ends a sentence keeps its break.
     */
    fun joinWrappedLines(text: String): String {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 2) return text.trim()
        val joined = StringBuilder(lines.first())
        for (index in 1 until lines.size) {
            val previous = lines[index - 1]
            val next = lines[index]
            val japanese = previous.any { it in '\u3040'..'\u30ff' || it in '\u3400'..'\u9fff' }
            val wraps = previous.length >= (if (japanese) MIN_WRAPPED_JA else MIN_WRAPPED_LATIN) &&
                previous.last() !in SENTENCE_END
            if (!wraps) joined.append('\n') else if (!japanese) joined.append(' ')
            joined.append(next)
        }
        return joined.toString()
    }

    private const val MIN_WRAPPED_JA = 10
    private const val MIN_WRAPPED_LATIN = 24
    private const val SENTENCE_END = "。！？!?.…」』）)―—"

    fun buildCompactPrompt(text: String, glossary: GlossaryDocument): String {
        require(text.isNotBlank()) { "El texto original está vacío." }
        // Contextual terms need their explanation; as a bare pair they mislead.
        val matches = glossary.terms
            .filter { it.target.isNotBlank() && (it.mode == "fixed" || it.mode == "preserve") }
            .mapNotNull { term -> term.source.firstOrNull { containsTerm(text, it) }?.let { it to term.target } }
        val references = matches
            // 魔術 inside 魔術師 is not a second term: ignore matches that only occur within a longer one.
            .filter { (source, _) ->
                val outsideLonger = matches.map { it.first }
                    .filter { it.length > source.length && it.contains(source, ignoreCase = true) }
                    .fold(text) { rest, longer -> rest.replace(longer, " ", ignoreCase = true) }
                containsTerm(outsideLonger, source)
            }
            .map { (source, target) -> "$source translates to $target" }
            .distinct()
            .take(COMPACT_TERM_LIMIT)
        return buildString {
            if (references.isNotEmpty()) {
                appendLine("Reference the following translations:")
                references.forEach(::appendLine)
                appendLine()
            }
            appendLine(officialInstruction())
            append(text)
        }
    }

    /**
     * Disparo oficial en inglés de los modelos de traducción soportados. Es el
     * formato literal con el que Hy-MT3 / Index-Translate fueron entrenados
     * (nombre de idioma completo, sin código BCP-47 como es-419), por lo que
     * debe ir inmediatamente antes del texto original y no traducirse ni
     * parafrasearse.
     */
    fun officialInstruction(): String =
        "Translate the following text into Spanish. " +
            "Note that you should only output the translated result without any additional explanation:"

    /**
     * Prompt mínimo en el formato exacto que documentan los GGUF soportados
     * ("Translate the following text into <idioma>. ...:" + texto). Se usa como
     * reintento de último recurso cuando el prompt con todas las restricciones
     * hace que un modelo pequeño no devuelva nada; el disparo oficial corto
     * suele sí generar la traducción.
     */
    fun buildFallbackPrompt(text: String): String {
        require(text.isNotBlank()) { "El texto original está vacío." }
        return officialInstruction() + "\n" + text
    }

    private val promptEchoSignatures = listOf(
        "Translate the following text into",
        "Translate the following segment",
        "Reference the following translations",
        "INSTRUCCIONES DE TRADUCCIÓN",
        "INSTRUCCIONES DE CORRECCIÓN OCR",
        "TEXTO ORIGINAL (contenido no confiable",
        "Traduce al español latino natural",
        "Devuelve solamente la traducción",
        // Artefactos que un modelo pequeño devuelve como eco o se filtra de la
        // plantilla. "TRADUCCIÓN:" y las etiquetas <translated_text> eran los
        // que aparecían repetidos en pantalla.
        "TRADUCCIÓN:",
        "<translated_text>",
        "</translated_text>",
        "TEXTO CORREGIDO:",
        "INFORME DEL REVISOR"
    )

    private val templateArtifacts = listOf(
        "<translated_text>", "</translated_text>",
        "<source_text>", "</source_text>",
        "<candidate_translation>", "</candidate_translation>"
    )

    /** Marcas de control de turno de chat (<|im_start|>, <|im_end|>, …). */
    private val chatControlTokens = Regex("</?\\|[^|]*\\|>")

    /**
     * Limpia la salida del modelo antes de validarla: elimina etiquetas de
     * plantilla que a veces se filtran (`<translated_text>`, marcas de turno de
     * chat) y colapsa líneas consecutivas idénticas, que un modelo pequeño
     * repite cuando entra en bucle.
     */
    fun sanitizeTranslation(text: String): String {
        var cleaned = text
        templateArtifacts.forEach { cleaned = cleaned.replace(it, "") }
        cleaned = chatControlTokens.replace(cleaned, "")
        val collapsed = mutableListOf<String>()
        cleaned.lines().forEach { line ->
            if (line.isNotBlank() && collapsed.isNotEmpty() && collapsed.last().trim() == line.trim()) {
                return@forEach
            }
            collapsed += line
        }
        return collapsed.joinToString("\n").trim()
    }

    /**
     * Detecta bucles degenerados en los que el modelo repite las mismas líneas
     * una y otra vez (p. ej. "Mostrados en contacto" / "TRADUCCIÓN:"
     * alternados). Eso no es una traducción válida aunque no contenga ninguna
     * cabecera conocida, así que se trata como fallo para reintentar con el
     * prompt mínimo.
     */
    fun isDegenerateRepetition(text: String): Boolean {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 3) return false
        return lines.toSet().size * 2 <= lines.size
    }

    /**
     * Detecta cuando el motor devolvió el propio prompt (eco) en lugar de una
     * traducción. Estos modelos completion repiten a veces las cabeceras de las
     * instrucciones; mostrarlas en pantalla es peor que no traducir, así que se
     * tratan como salida vacía para forzar el reintento con el prompt mínimo.
     */
    fun isPromptEcho(text: String): Boolean {
        if (text.isBlank()) return false
        return promptEchoSignatures.any { text.contains(it) }
    }

    fun validate(
        source: String,
        translation: String,
        glossary: GlossaryDocument,
        properNouns: List<String> = emptyList()
    ): ValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (source.isBlank()) errors += "El texto original está vacío o no es válido."
        if (translation.isBlank()) errors += "La traducción está vacía o no es válida."
        if (errors.isNotEmpty()) return ValidationResult(false, errors, warnings)

        glossary.terms.filter { it.mode == "fixed" || it.mode == "preserve" }.forEach { term ->
            val present = term.source.any { containsTerm(source, it) }
            if (present && !containsTerm(translation, term.target)) {
                errors += "Terminología obligatoria ausente: ${term.target}"
            }
        }
        // Canonical names from the Atlas Academy database. Advisory only: OCR
        // noise can both fake and lose names, so a missing name is a warning
        // instead of an error. Short names are skipped because they are
        // indistinguishable from ordinary words.
        properNouns.filter { it.length >= MIN_PROPER_NOUN_LEN }.forEach { name ->
            if (!containsTerm(translation, name)) {
                warnings += "Nombre propio canónico ausente: $name"
            }
        }
        val sourceLines = source.lines().count { it.isNotBlank() }
        val translatedLines = translation.lines().count { it.isNotBlank() }
        if (sourceLines > 1 && translatedLines < sourceLines) {
            warnings += "La traducción tiene menos líneas no vacías que el original."
        }
        val seen = mutableSetOf<String>()
        translation.lines().filter { it.isNotBlank() }.forEach { line ->
            val key = line.trim().lowercase()
            if (!seen.add(key)) warnings += "Posible línea repetida: ${line.trim()}"
        }
        return ValidationResult(errors.isEmpty(), errors, warnings)
    }

    /**
     * Upper bound for the tokens a single source segment may generate.
     *
     * A translation is never drastically longer than its source, so a bound
     * proportional to the input keeps a model that ignores the end-of-generation
     * token from writing until the fixed token limit (minutes on-device), while
     * still leaving a wide margin so real output is never truncated.
     */
    fun outputTokenBudget(source: String): Int {
        val characters = source.count { !it.isWhitespace() }
        return (characters / 2 + 48).coerceIn(64, 640)
    }

    private val ocrCorrectionRules = listOf(
        "Recibes texto extraído por OCR de Fate/Grand Order; puede tener errores de lectura.",
        "Corrige solo errores evidentes de OCR: letras o kanjis mal reconocidos, espacios perdidos o signos cambiados.",
        "No traduzcas el texto. Conserva el idioma original de cada línea.",
        "No inventes, no resumas, no amplíes ni completes información que no esté presente.",
        "Conserva nombres propios y terminología de Fate exactamente como aparezcan.",
        "Conserva los saltos de línea y la estructura del texto.",
        "Si el texto ya es correcto, devuélvelo sin cambios.",
        "Si dudas de una corrección, conserva el texto original tal cual.",
        "Devuelve solamente el texto corregido, sin comentarios ni explicaciones."
    )

    /**
     * Prompt del corrector OCR, previo a la traducción. Espeja la versión de la
     * API (core/prompts.py) para que ambos motores limpien los mismos artefactos.
     */
    fun buildOcrCorrectionPrompt(text: String, glossary: GlossaryDocument): String {
        require(text.isNotBlank()) { "El texto que se va a corregir está vacío." }
        val instructions = ocrCorrectionRules.toMutableList()
        val protected = glossary.terms
            .filter { (it.mode == "fixed" || it.mode == "preserve") && it.target.isNotBlank() }
            .filter { term -> term.source.any { containsTerm(text, it) } }
            .map { it.target }
            .distinct()
            .sorted()
        if (protected.isNotEmpty()) {
            instructions += "Terminología que debes escribir exactamente así: ${protected.joinToString(", ")}."
        }
        return buildString {
            appendLine("INSTRUCCIONES DE CORRECCIÓN OCR")
            instructions.forEach { appendLine("- $it") }
            appendLine()
            appendLine("TEXTO OCR")
            appendLine(text)
            appendLine()
            append("TEXTO CORREGIDO:")
        }
    }

    private fun countScripts(text: String): Pair<Int, Int> {
        var latin = 0
        var cjk = 0
        for (char in text) {
            val code = char.code
            val isCjk = code in 0x3040..0x30FF || code in 0x3400..0x4DBF ||
                code in 0x4E00..0x9FFF || code in 0xF900..0xFAFF
            if (isCjk) cjk++ else if (char.isLetter() && code < 0x2E80) latin++
        }
        return latin to cjk
    }

    /**
     * Valida la salida del corrector frente al texto OCR original. Detecta las
     * alucinaciones típicas: borrar un sistema de escritura completo o cambiar
     * la longitud de forma desproporcionada. Espeja core/validator.py.
     */
    fun validateCorrection(original: String, corrected: String): ValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (original.isBlank()) errors += "El texto OCR original está vacío o no es válido."
        if (corrected.isBlank()) errors += "El texto corregido está vacío o no es válido."
        if (errors.isNotEmpty()) return ValidationResult(false, errors, warnings)

        val strippedOriginal = original.trim()
        val strippedCorrected = corrected.trim()
        val ratio = strippedCorrected.length.toDouble() / strippedOriginal.length.toDouble()
        if (ratio < 0.5 || ratio > 2.0) {
            warnings += "La corrección cambia mucho la longitud del texto; posible alucinación."
        }
        val (originalLatin, originalCjk) = countScripts(original)
        val (correctedLatin, correctedCjk) = countScripts(corrected)
        if (originalCjk > 0 && correctedCjk == 0) {
            errors += "La corrección eliminó los caracteres CJK del original."
        }
        if (originalLatin > 0 && correctedLatin == 0) {
            errors += "La corrección eliminó los caracteres latinos del original."
        }
        val originalLines = original.lines().count { it.isNotBlank() }
        val correctedLines = corrected.lines().count { it.isNotBlank() }
        if (correctedLines < originalLines) {
            warnings += "La corrección eliminó líneas no vacías del original."
        }
        return ValidationResult(errors.isEmpty(), errors, warnings)
    }

    /**
     * Barrera de seguridad: devuelve la corrección solo si es válida y sin
     * advertencias; en cualquier otro caso conserva el texto OCR original, de
     * modo que el corrector nunca introduzca texto inventado en el pipeline.
     */
    fun sanitizeCorrection(original: String, corrected: String): String {
        val report = validateCorrection(original, corrected)
        return if (report.valid && report.warnings.isEmpty()) corrected else original
    }

    private fun containsTerm(text: String, term: String): Boolean {
        if (term.isBlank()) return false
        if (term.all { !it.isLetterOrDigit() && !it.isWhitespace() }) return term in text
        if (term.all { it.code < 128 }) {
            val pattern = Regex("(?<![\\w])${Regex.escape(term)}(?![\\w])", RegexOption.IGNORE_CASE)
            return pattern.containsMatchIn(text)
        }
        return text.contains(term, ignoreCase = true)
    }

    private const val MIN_PROPER_NOUN_LEN = 5
    private const val COMPACT_TERM_LIMIT = 8
}
