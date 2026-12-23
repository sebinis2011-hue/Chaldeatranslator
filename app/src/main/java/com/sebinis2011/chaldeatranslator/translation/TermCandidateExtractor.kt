package com.sebinis2011.chaldeatranslator.translation

/**
 * Detecta posibles nombres propios en el texto OCR para proponerlos como
 * términos aprendidos. En Fate/Grand Order los nombres de personajes y
 * Servants aparecen casi siempre en katakana (p. ej. マシュ, オジマンディアス),
 * así que se buscan secuencias de katakana (incluido el punto medio ・ que une
 * nombre y apellido) y se descartan las palabras funcionales y lo que ya está
 * en el glosario.
 *
 * Es lógica pura: no depende de Android y se prueba en CI.
 */
object TermCandidateExtractor {
    // Katakana de ancho completo (ァ–ヺ) más la marca de sonido largo ー y el
    // punto medio ・. Las secuencias de 2 o más caracteres forman un candidato.
    private val katakanaRun = Regex("[ァ-ヺー・]{2,}")

    private const val MIN_LENGTH = 2
    private const val MAX_LENGTH = 20

    /**
     * Palabras habituales de la interfaz y de los sistemas de FGO que no
     * interesa aprender como término: aparecerían en cada diálogo y solo
     * añadirían ruido al glosario.
     */
    private val stopWords = setOf(
        "マスター", "サーヴァント", "クラス", "スキル", "レベル", "クエスト",
        "バトル", "ターン", "ダメージ", "カード", "コマンド", "スペル",
        "セイバー", "アーチャー", "ランサー", "ライダー", "キャスター",
        "アサシン", "バーサーカー", "メニュー", "スタート", "タップ",
        "ボタン", "アイテム", "ポイント", "ショップ", "ログイン", "ボーナス",
        "ステータス", "イベント", "ミッション", "フレンド", "パーティー",
        "サポート", "ゲージ", "アタック", "エクストラ", "シールド", "リスト"
    )

    /**
     * Devuelve los candidatos de una o varias líneas OCR, sin repetir y
     * excluyendo los términos ya conocidos ([known], normalmente las fuentes
     * del glosario integrado y del de usuario).
     */
    fun extract(texts: List<String>, known: Set<String>): List<String> {
        val knownNormalized = known.mapTo(HashSet()) { it.trim().lowercase() }
        val results = linkedSetOf<String>()
        texts.forEach { text ->
            katakanaRun.findAll(text).forEach { match ->
                val token = match.value.trim('・')
                if (!isCandidate(token, knownNormalized)) return@forEach
                results += token
            }
        }
        return results.toList()
    }

    private fun isCandidate(token: String, knownNormalized: Set<String>): Boolean {
        if (token.length !in MIN_LENGTH..MAX_LENGTH) return false
        // Un candidato debe tener al menos dos katakana reales, no solo ー o ・.
        if (token.count { it != 'ー' && it != '・' } < MIN_LENGTH) return false
        if (token in stopWords) return false
        return token.lowercase() !in knownNormalized
    }
}
