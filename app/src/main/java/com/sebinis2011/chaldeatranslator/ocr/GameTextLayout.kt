package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextRegion

/** Conservative FGO UI filter. Unknown text is retained for the translator. */
enum class GameTextKind { DIALOGUE, LOCATION, UI, OTHER }

data class GameTextGroup(val kind: GameTextKind, val regions: List<TextRegion>)

object GameTextLayout {
    private val uiPattern = Regex(
        pattern = """(?i)^(?:MENU|LOG|AUTO|SKIP(?:\s*[Y▶►▸>»]){0,3}|AP|BP|EXP|Lv\.?\s*\d*|HP|ATK|NP|CE|QP|\d{1,4}(?:/\d{1,4})?|残り\s*\d+日?|期間限定|ウィークリー|ミッション|フレンド|召喚|強化|編成|閉じる|ヘルプ)$"""
    )
    private val menuLabels = listOf(
        "サーヴァント強化", "サーヴァントスキル強化", "概念礼装強化",
        "概念礼装強化＆進化", "霊基再臨", "サーヴァント進化",
    )
    private val locationTokens = listOf(
        "特異点", "バビロン", "ウルク", "ジグラット", "高台", "廃都",
        "湿原", "神殿", "城壁", "原", "門", "市街", "観測所", "大使館"
    )

    fun classify(region: TextRegion, imageWidth: Int, imageHeight: Int): GameTextKind {
        val text = region.text.trim()
        if (text.isEmpty()) return GameTextKind.OTHER
        if (uiPattern.matches(text) || menuLabels.any(text::contains) || isTinyNoise(text)) {
            return GameTextKind.UI
        }
        if (locationTokens.any(text::contains)) return GameTextKind.LOCATION
        val centerY = (region.bounds.top + region.bounds.bottom) / 2f
        val lowerScreen = centerY >= imageHeight * 0.56f
        val hasJapanese = text.any { it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' }
        val dialogueLikeLength = text.codePointCount(0, text.length) >= 5
        if (lowerScreen && hasJapanese && dialogueLikeLength) return GameTextKind.DIALOGUE
        val widthRatio = region.bounds.width.toFloat() / imageWidth.coerceAtLeast(1)
        if (region.bounds.top < imageHeight * 0.18f && widthRatio > 0.22f && hasJapanese) {
            return GameTextKind.LOCATION
        }
        return GameTextKind.OTHER
    }

    /** Counters and HUD abbreviations: nothing to translate even on a full screen. */
    private val hudPattern = Regex(
        """(?i)^(?:MENU|LOG|AUTO|SKIP(?:\s*[Y▶►▸>»]){0,3}|AP|BP|EXP|Lv\.?\s*\d*|HP|ATK|NP|CE|QP|[\d\s/:.,%+×x-]+)$"""
    )

    /** Full-screen mode: keep menus and labels, drop numbers and icon noise. */
    fun isScreenText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || hudPattern.matches(trimmed) || isTinyNoise(trimmed)) return false
        if (trimmed.any { it in '\u3040'..'\u30ff' || it in '\u3400'..'\u9fff' }) return true
        return trimmed.count { it.isLetter() } >= 3
    }

    fun group(result: OcrResult): List<GameTextGroup> {
        val grouped = result.regions.groupBy { classify(it, result.imageWidth, result.imageHeight) }
        return GameTextKind.values().mapNotNull { kind ->
            grouped[kind]
                ?.sortedWith(compareBy<TextRegion>({ it.bounds.top }, { it.bounds.left }))
                ?.takeIf { it.isNotEmpty() }
                ?.let { GameTextGroup(kind, it) }
        }
    }

    /**
     * Drops furigana: small kana printed right above a larger line. It repeats
     * the reading of that line and the OCR garbles it differently every time.
     */
    fun withoutRuby(regions: List<TextRegion>): List<TextRegion> = regions.filterNot { ruby ->
        val small = ruby.bounds
        ruby.text.all { it in '\u3040'..'\u30ff' || it.isWhitespace() } &&
            regions.any { base ->
                val line = base.bounds
                val shared = minOf(small.right, line.right) - maxOf(small.left, line.left)
                small.height <= line.height * 0.65f &&
                    shared >= small.width * 0.8f &&
                    small.top < line.top &&
                    small.bottom >= line.top - small.height / 2 &&
                    small.bottom <= line.top + line.height * 0.35f
            }
    }

    private fun isTinyNoise(text: String): Boolean {
        val compact = text.replace(" ", "")
        if (compact.length <= 1 && compact.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' }) return true
        // Name-plate rules and dash runs read as text would widen the dialogue box.
        if (compact.all { it in "ー一—―－‐_|｜=~〜-" }) return true
        return compact.matches(Regex("""^[.·・,，:：;；!！?？]+$"""))
    }
}
