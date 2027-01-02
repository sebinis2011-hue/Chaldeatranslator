package com.sebinis2011.chaldeatranslator.translation

/**
 * Answers without running the model when the whole text is already known: game
 * buttons, glossary terms and servant name plates. Each inference costs seconds
 * on a phone, and a small model often gets one-word labels wrong.
 */
object InstantTranslator {
    private val uiLabels = mapOf(
        "閉じる" to "Cerrar", "決定" to "Aceptar", "戻る" to "Volver", "キャンセル" to "Cancelar",
        "はい" to "Sí", "いいえ" to "No", "次へ" to "Siguiente", "開始" to "Empezar",
        "召喚" to "Invocación", "強化" to "Mejorar", "編成" to "Formación",
        "ミッション" to "Misiones", "フレンド" to "Amigos", "ショップ" to "Tienda",
        "マイルーム" to "Mi habitación", "お知らせ" to "Avisos", "メニュー" to "Menú",
        "アナウンス" to "Anuncio", "設定" to "Ajustes", "ヘルプ" to "Ayuda", "一覧" to "Lista",
        "ストーリー" to "Historia", "期間限定" to "Tiempo limitado",
        "プレゼントボックス" to "Caja de regalos",
    )
    private val recordSuffix = Regex("""\s*[(（][^()（）]*[)）]$""")

    fun translate(text: String, glossary: GlossaryDocument, atlas: AtlasNamesIndex?): String? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        return lines.map { translateLine(it, glossary, atlas) ?: return null }.joinToString("\n")
    }

    private fun translateLine(line: String, glossary: GlossaryDocument, atlas: AtlasNamesIndex?): String? {
        val term = glossary.terms.firstOrNull { term ->
            (term.mode == "fixed" || term.mode == "preserve") && term.target.isNotBlank() &&
                term.source.any { it.equals(line, ignoreCase = true) }
        }
        if (term != null) return term.target
        uiLabels[line]?.let { return it }
        return atlas?.find(line)
            ?.firstOrNull { it.entry.type == "servant" && it.entry.ja == line }
            ?.display?.replace(recordSuffix, "")
    }
}
