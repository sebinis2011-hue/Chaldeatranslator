package com.sebinis2011.chaldeatranslator.translation

/**
 * Parser endurecido de la respuesta por lotes `[[OCR_NNN]] texto`.
 *
 * Reglas:
 *  - acepta 1 a 4 digitos (el modelo a veces omite el relleno a 3);
 *  - ignora lineas de valla Markdown;
 *  - si un id aparece dos veces, conserva la primera aparicion (un duplicado
 *    del modelo no debe sobrescribir una traduccion ya valida);
 *  - las lineas de continuacion se unen con un espacio.
 */
object MarkedBatchParser {
    private val marker = Regex("""^\s*\[\[OCR_(\d{1,4})]]\s*(.*)$""")

    fun parse(output: String): Map<Int, String> {
        val parsed = linkedMapOf<Int, String>()
        var currentId: Int? = null
        val currentText = StringBuilder()

        fun flush() {
            val id = currentId ?: return
            val value = currentText.toString().trim()
            if (value.isNotBlank() && id !in parsed) parsed[id] = value
            currentId = null
            currentText.setLength(0)
        }

        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim().removePrefix("```").removeSuffix("```").trim()
            val match = marker.matchEntire(line)
            if (match != null) {
                flush()
                currentId = match.groupValues[1].toIntOrNull()
                currentText.append(match.groupValues[2])
            } else if (currentId != null && line.isNotBlank()) {
                if (currentText.isNotEmpty()) currentText.append(' ')
                currentText.append(line)
            }
        }
        flush()
        return parsed
    }
}
