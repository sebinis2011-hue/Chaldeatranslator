package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextRegion

/** Conservative FGO UI filter. Unknown text is retained for the translator. */
enum class GameTextKind { DIALOGUE, SPEAKER, LOCATION, UI, OTHER }

data class GameTextGroup(val kind: GameTextKind, val regions: List<TextRegion>)

object GameTextLayout {
    private val uiPattern = Regex(
        pattern = """(?i)^(?:MENU|AP|BP|EXP|Lv\.?\s*\d*|HP|ATK|NP|CE|QP|\d{1,4}(?:/\d{1,4})?|残り\s*\d+日?|期間限定|ウィークリー|ミッション|フレンド|召喚|強化|編成|閉じる|ヘルプ)$"""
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
        val centerY = (region.bounds.top + region.bounds.bottom) / 2f
        val hasJapanese = text.any { it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' }
        val codePoints = text.codePointCount(0, text.length)
        val widthRatio = region.bounds.width.toFloat() / imageWidth.coerceAtLeast(1)
        val compactText = text.replace(" ", "")
        val isLocationLabel = locationTokens.any { token ->
            compactText == token ||
                (token.codePointCount(0, token.length) > 1 && compactText.endsWith(token)) ||
                (compactText.startsWith(token) && codePoints <= 4)
        }
        if (isLocationLabel) return GameTextKind.LOCATION

        // FGO's speaker name is a short, narrow label above the body text.
        // Keep it untouched instead of merging it into the dialogue paragraph.
        if (hasJapanese && codePoints in 1..6 && widthRatio < 0.12f &&
            centerY >= imageHeight * 0.22f && centerY < imageHeight * 0.56f
        ) return GameTextKind.SPEAKER

        val lowerScreen = centerY >= imageHeight * 0.56f
        val dialogueLikeLength = codePoints >= 5
        if (lowerScreen && hasJapanese && (dialogueLikeLength || centerY >= imageHeight * 0.72f)) {
            return GameTextKind.DIALOGUE
        }
        if (region.bounds.top < imageHeight * 0.18f && widthRatio > 0.22f && hasJapanese) {
            return GameTextKind.LOCATION
        }
        return GameTextKind.OTHER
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

    private fun isTinyNoise(text: String): Boolean {
        val compact = text.replace(" ", "")
        if (compact.length <= 1 && compact.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' }) return true
        return compact.matches(Regex("""^[.·・,，:：;；!！?？]+$"""))
    }
}
