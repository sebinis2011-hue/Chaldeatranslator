package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextRegion

/** Conservative FGO UI filter. Unknown text is retained for the translator. */
enum class GameTextKind { DIALOGUE, LOCATION, UI, OTHER }

data class GameTextGroup(val kind: GameTextKind, val regions: List<TextRegion>)

object GameTextLayout {
    private val uiPattern = Regex(
        pattern = """(?i)^(?:MENU|AP|BP|EXP|Lv\.?\s*\d*|HP|ATK|NP|CE|QP|AUTO|SKIP|SKIPH|LOG|\d{1,4}(?:/\d{1,4})?|残り\s*\d+日?|期間限定|ウィークリー|ミッション|フレンド|召喚|強化|編成|閉じる|ヘルプ)$"""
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
        if (
            uiPattern.matches(text) ||
            menuLabels.any(text::contains) ||
            isTinyNoise(text) ||
            isRightRailUi(region, imageWidth) ||
            isSmallJapaneseNoise(region, imageWidth, imageHeight)
        ) {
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

    /**
     * Keeps short Japanese glyphs and dash fragments when they sit inline with
     * a real dialogue region. Paddle can split the first glyph/prefix into a
     * tiny independent box; dropping it leaves Japanese text visible beside
     * the translated overlay.
     */
    fun isInlineDialogueFragment(
        region: TextRegion,
        allRegions: List<TextRegion>,
        imageWidth: Int,
        imageHeight: Int,
    ): Boolean {
        val text = region.text.trim()
        val codePoints = text.codePointCount(0, text.length)
        val japaneseGlyph = codePoints in 1..2 && text.any(::isJapanese)
        val dashPrefix = codePoints in 1..3 && text.all { it in "—―ー−‐- " }
        if (!japaneseGlyph && !dashPrefix) return false
        val bounds = region.bounds
        val centerY = (bounds.top + bounds.bottom) / 2f
        if (centerY < imageHeight * 0.52f) return false

        return allRegions.any { other ->
            val otherText = other.text.trim()
            if (other === region || otherText.codePointCount(0, otherText.length) < 4) {
                return@any false
            }
            if (!otherText.any(::isJapanese) ||
                classify(other, imageWidth, imageHeight) == GameTextKind.UI
            ) return@any false

            val otherBounds = other.bounds
            val lineDistance = kotlin.math.abs(
                centerY - (otherBounds.top + otherBounds.bottom) / 2f
            )
            val maxHeight = maxOf(bounds.height, otherBounds.height)
            val horizontalGap = maxOf(
                0,
                maxOf(bounds.left, otherBounds.left) - minOf(bounds.right, otherBounds.right)
            )
            lineDistance <= maxHeight * 0.68f &&
                horizontalGap <= maxOf(24f, maxHeight * 1.35f)
        }
    }

    private fun isJapanese(char: Char): Boolean =
        char in '\\u3040'..'\\u30ff' || char in '\\u3400'..'\\u9fff'

    fun group(result: OcrResult): List<GameTextGroup> {
        val grouped = result.regions.groupBy { classify(it, result.imageWidth, result.imageHeight) }
        return GameTextKind.values().mapNotNull { kind ->
            grouped[kind]
                ?.sortedWith(compareBy<TextRegion>({ it.bounds.top }, { it.bounds.left }))
                ?.takeIf { it.isNotEmpty() }
                ?.let { GameTextGroup(kind, it) }
        }
    }

    private fun isRightRailUi(region: TextRegion, imageWidth: Int): Boolean {
        val text = region.text.trim()
        val codePoints = text.codePointCount(0, text.length)
        return region.bounds.left >= imageWidth * 0.90f &&
            codePoints <= 6 &&
            region.bounds.width <= imageWidth * 0.12f
    }

    /** Tiny one-glyph Japanese boxes are usually furigana/noise, not dialogue. */
    private fun isSmallJapaneseNoise(region: TextRegion, imageWidth: Int, imageHeight: Int): Boolean {
        val text = region.text.trim()
        val hasJapanese = text.any { it in '\u3040'..'\u30ff' || it in '\u3400'..'\u9fff' }
        return hasJapanese &&
            text.codePointCount(0, text.length) == 1 &&
            region.bounds.height <= imageHeight * 0.045f &&
            region.bounds.width <= imageWidth * 0.05f
    }

    private fun isTinyNoise(text: String): Boolean {
        val compact = text.replace(" ", "")
        if (compact.length <= 1 && compact.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' }) return true
        return compact.matches(Regex("""^[.·・,，:：;；!！?？]+$"""))
    }
}
