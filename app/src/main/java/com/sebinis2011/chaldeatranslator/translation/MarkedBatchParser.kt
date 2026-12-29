package com.sebinis2011.chaldeatranslator.translation

/**
 * Parseo endurecido de las traducciones por lotes con etiquetas `[[OCR_NNN]]`.
 *
 * El modelo local puede fallar de tres formas peligrosas: omitir una etiqueta,
 * duplicarla o reordenarla. Cualquiera de las tres haría que la traducción de
 * un bloque se muestre sobre el texto de otro, o que un bloque se quedara sin
 * traducción aparente. Por eso [parse] solo devuelve un resultado cuando TODAS
 * las etiquetas esperadas están presentes exactamente una vez y ninguna de más,
 * en cualquier orden (el orden no importa: cada traducción se empareja con su
 * índice). Ante cualquier anomalía devuelve un mapa vacío para que el servicio
 * traduzca cada bloque de forma individual: nunca se asigna mal una traducción.
 *
 * Es lógica pura y se prueba en la JVM.
 */
object MarkedBatchParser {
    private val MARKER = Regex("""^\s*(?:```+)?\s*\[\[OCR_(\d{1,3})]]\s*:?\s*(.*)$""")

    /**
     * @param output respuesta del modelo con etiquetas `[[OCR_NNN]] texto`.
     * @param expectedIndices índices esperados, en el orden en que se enviaron.
     * @return traducciones por índice, o un mapa vacío si el resultado no es
     *   fiable (falta una etiqueta, hay duplicados o hay índices ajenos).
     */
    fun parse(output: String, expectedIndices: List<Int>): Map<Int, String> {
        if (expectedIndices.isEmpty()) return emptyMap()
        val segments = LinkedHashMap<Int, StringBuilder>()
        val seenIds = HashSet<Int>()
        var duplicated = false
        var currentId: Int? = null
        val currentText = StringBuilder()

        fun flush() {
            val id = currentId ?: return
            val value = currentText.toString().trim()
            if (value.isNotBlank()) segments.getOrPut(id) { StringBuilder() }.also { builder ->
                if (builder.isNotEmpty()) builder.append(' ')
                builder.append(value)
            }
            currentId = null
            currentText.setLength(0)
        }

        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            if (line.isEmpty() && currentId == null) return@forEach
            val match = MARKER.matchEntire(line)
            if (match != null) {
                flush()
                val parsedId = match.groupValues[1].toIntOrNull()
                currentId = parsedId
                if (parsedId != null) {
                    if (!seenIds.add(parsedId)) duplicated = true
                    if (match.groupValues[2].isNotBlank()) {
                        currentText.append(match.groupValues[2])
                    }
                }
            } else if (currentId != null && line.isNotBlank()) {
                if (currentText.isNotEmpty()) currentText.append(' ')
                currentText.append(line)
            }
        }
        flush()

        val expectedSet = expectedIndices.toHashSet()
        // Índices que el modelo inventó o duplicó hacen toda la respuesta
        // sospechosa: sin esta comprobación, un desplazamiento de etiquetas
        // asignaría una traducción al bloque equivocado.
        val unexpected = segments.keys.any { it !in expectedSet }
        val missing = expectedIndices.any { index -> segments[index].isNullOrBlank() }
        if (duplicated || unexpected || missing) return emptyMap()

        val result = LinkedHashMap<Int, String>()
        expectedIndices.forEach { index ->
            val text = segments[index]?.toString()?.trim().orEmpty()
            if (text.isBlank()) return emptyMap()
            result[index] = text
        }
        return result
    }
}
