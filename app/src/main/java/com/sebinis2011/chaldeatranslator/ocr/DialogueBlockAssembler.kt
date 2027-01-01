package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import kotlin.math.max
import kotlin.math.min

/**
 * Groups OCR fragments into visual lines and dialogue paragraphs.
 *
 * Horizontal Japanese/Latin text is read left-to-right within a line and
 * top-to-bottom across lines. Vertical Japanese columns are read top-to-bottom
 * within each column and right-to-left across columns.
 */
object DialogueBlockAssembler {
    data class Block(val region: TextRegion, val sourceRegions: Int, val vertical: Boolean = false)

    private data class Line(val regions: MutableList<TextRegion>) {
        val bounds: TextBounds get() = union(regions.map { it.bounds })
    }

    private data class Column(val regions: MutableList<TextRegion>) {
        val bounds: TextBounds get() = union(regions.map { it.bounds })
    }

    fun assemble(regions: List<TextRegion>, imageWidth: Int, imageHeight: Int): List<Block> {
        require(imageWidth > 0 && imageHeight > 0)
        val candidates = regions.filter { it.text.isNotBlank() }
        if (candidates.isEmpty()) return emptyList()

        val (vertical, horizontal) = candidates.partition { isVerticalJapanese(it, candidates) }
        val result = mutableListOf<Block>()
        if (vertical.isNotEmpty()) result += assembleVertical(vertical)
        if (horizontal.isNotEmpty()) result += assembleHorizontal(horizontal, imageWidth)
        return result.sortedWith(Comparator { first, second ->
            val topOrder = first.region.bounds.top.compareTo(second.region.bounds.top)
            if (topOrder != 0) topOrder
            else if (first.vertical && second.vertical) {
                second.region.bounds.left.compareTo(first.region.bounds.left)
            } else {
                first.region.bounds.left.compareTo(second.region.bounds.left)
            }
        })
    }

    private fun isVerticalJapanese(region: TextRegion, allRegions: List<TextRegion>): Boolean {
        if (!containsJapanese(region.text)) return false
        val bounds = region.bounds
        val codePoints = region.text.codePointCount(0, region.text.length)
        // A multi-character tall box is a clear vertical-column candidate.
        if (bounds.height.toFloat() >= bounds.width * 2.2f) return true
        if (codePoints >= 2 && bounds.height.toFloat() >= bounds.width * 1.18f) return true
        // Paddle may return one glyph per box. Infer a vertical column only when
        // another Japanese glyph is stacked at nearly the same x coordinate.
        if (bounds.height.toFloat() < bounds.width * 0.72f) return false
        return allRegions.any { other ->
            if (other === region || !containsJapanese(other.text)) return@any false
            // Do not infer vertical writing from a nearby horizontal line.
            // A supporting fragment must itself have a column-like bounding box.
            val otherBounds = other.bounds
            if (otherBounds.width.toFloat() > otherBounds.height * 1.15f) return@any false
            val a = bounds
            val b = otherBounds
            val horizontalOverlap = max(0, min(a.right, b.right) - max(a.left, b.left))
            val overlapRatio = horizontalOverlap.toFloat() / min(a.width, b.width).coerceAtLeast(1)
            val xDistance = kotlin.math.abs(centerX(a) - centerX(b))
            val yDistance = kotlin.math.abs(centerY(a) - centerY(b))
            val aligned = overlapRatio >= 0.30f || xDistance <= max(a.width, b.width) * 0.55f
            val stacked = yDistance >= min(a.height, b.height) * 0.45f &&
                yDistance <= max(a.height, b.height) * 1.9f
            aligned && stacked
        }
    }

    private fun containsJapanese(text: String): Boolean = text.any {
        it in '\u3040'..'\u30ff' || it in '\u3400'..'\u9fff'
    }

    /**
     * Concatenates OCR fragments that belong to the same line or column.
     *
     * Japanese does not separate words with spaces, so adjacent kana/kanji
     * fragments are glued together. Latin fragments, however, are split at
     * spaces by the recognizer: gluing them without a separator corrupts the
     * source ("Use your" + "Command Spell." must keep the space) and hurts the
     * English-to-Spanish translation. A space is therefore inserted only
     * between two fragments when both sides are Latin word characters.
     */
    private fun joinFragments(regions: List<TextRegion>): String {
        val builder = StringBuilder()
        regions.forEachIndexed { index, region ->
            val text = region.text.trim()
            if (text.isEmpty()) return@forEachIndexed
            if (index > 0 && needsSpaceBetween(regions[index - 1].text, text)) builder.append(' ')
            builder.append(text)
        }
        return builder.toString()
    }

    private fun needsSpaceBetween(previous: String, next: String): Boolean {
        val left = previous.trimEnd().lastOrNull() ?: return false
        val right = next.trimStart().firstOrNull() ?: return false
        // Japanese (and any CJK) text is written without inter-word spaces.
        if (containsJapanese(previous) || containsJapanese(next)) return false
        val leftIsWordish = left.isLetterOrDigit() || left in ",.;:!?%"
        return leftIsWordish && right.isLetterOrDigit()
    }

    private fun assembleVertical(regions: List<TextRegion>): List<Block> {
        val columns = mutableListOf<Column>()
        // Japanese vertical writing advances from the rightmost column to the left.
        regions.sortedWith(compareByDescending<TextRegion> { centerX(it.bounds) }
            .thenBy { it.bounds.top })
            .forEach { region ->
                val target = columns
                    .filter { sameVisualColumn(it.bounds, region.bounds) }
                    .minByOrNull { kotlin.math.abs(centerX(it.bounds) - centerX(region.bounds)) }
                if (target == null) columns += Column(mutableListOf(region))
                else target.regions += region
            }

        val orderedColumns = columns.sortedByDescending { centerX(it.bounds) }
        if (orderedColumns.isEmpty()) return emptyList()
        // A dialogue's columns usually form one compact text area. Split only
        // when the horizontal gap is clearly larger than a column itself.
        val paragraphs = mutableListOf<MutableList<Column>>()
        orderedColumns.forEach { column ->
            val previous = paragraphs.lastOrNull()
            val previousBounds = previous?.let { union(it.map(Column::bounds)) }
            val gap = previousBounds?.let { max(0, it.left - column.bounds.right) } ?: 0
            val allowedGap = previousBounds?.let { max(it.width, column.bounds.width) * 1.8f } ?: Float.MAX_VALUE
            // Columns of one text share height; a column far above or below does not.
            val sameBand = previousBounds == null ||
                verticalGap(previousBounds, column.bounds) <= column.bounds.width
            if (previous == null || !sameBand || gap.toFloat() > allowedGap) paragraphs += mutableListOf(column)
            else previous += column
        }

        return paragraphs.map { paragraph ->
            val ordered = paragraph.sortedByDescending { centerX(it.bounds) }
            val fragments = ordered.flatMap { column ->
                column.regions.sortedWith(compareBy<TextRegion>({ it.bounds.top }, { it.bounds.left }))
            }
            val text = ordered.joinToString("") { column ->
                joinFragments(column.regions.sortedBy { it.bounds.top })
            }.trim()
            val confidence = fragments.mapNotNull { it.confidence }
            Block(
                region = TextRegion(
                    text = text,
                    bounds = union(ordered.map(Column::bounds)),
                    confidence = confidence.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
                    languageTag = fragments.firstNotNullOfOrNull { it.languageTag },
                ),
                sourceRegions = fragments.size,
                vertical = true,
            )
        }.filter { it.region.text.isNotBlank() }
    }

    private fun assembleHorizontal(regions: List<TextRegion>, imageWidth: Int): List<Block> {
        val lines = mutableListOf<Line>()
        regions.sortedWith(compareBy<TextRegion>({ centerY(it.bounds) }, { it.bounds.left }))
            .forEach { region ->
                val target = lines
                    .filter { sameVisualLine(it.bounds, region.bounds) }
                    .minByOrNull { kotlin.math.abs(centerY(it.bounds) - centerY(region.bounds)) }
                if (target == null) lines += Line(mutableListOf(region))
                else target.regions += region
            }

        val orderedLines = lines.map { line ->
            line.regions.sortBy { it.bounds.left }
            line
        }.sortedWith(compareBy<Line>({ it.bounds.top }, { it.bounds.left }))

        val paragraphs = mutableListOf<MutableList<Line>>()
        orderedLines.forEach { line ->
            val previous = paragraphs.lastOrNull()
            if (previous != null && sameParagraph(union(previous.map(Line::bounds)), line.bounds, imageWidth)) {
                previous += line
            } else {
                paragraphs += mutableListOf(line)
            }
        }

        return paragraphs.map { paragraph ->
            val fragments = paragraph.flatMap { it.regions }
            val text = paragraph.joinToString("\n") { line ->
                joinFragments(line.regions.sortedBy { it.bounds.left })
            }.trim()
            val confidenceValues = fragments.mapNotNull { it.confidence }
            Block(
                region = TextRegion(
                    text = text,
                    bounds = union(paragraph.map(Line::bounds)),
                    confidence = confidenceValues.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
                    languageTag = fragments.firstNotNullOfOrNull { it.languageTag },
                ),
                sourceRegions = fragments.size,
            )
        }.filter { it.region.text.isNotBlank() }
    }

    private fun sameVisualLine(a: TextBounds, b: TextBounds): Boolean {
        val overlap = max(0, min(a.bottom, b.bottom) - max(a.top, b.top))
        val overlapRatio = overlap.toFloat() / min(a.height, b.height).coerceAtLeast(1)
        val centerDistance = kotlin.math.abs(centerY(a) - centerY(b))
        return overlapRatio >= 0.35f || centerDistance <= max(a.height, b.height) * 0.42f
    }

    private fun sameVisualColumn(a: TextBounds, b: TextBounds): Boolean {
        val overlap = max(0, min(a.right, b.right) - max(a.left, b.left))
        val overlapRatio = overlap.toFloat() / min(a.width, b.width).coerceAtLeast(1)
        val centerDistance = kotlin.math.abs(centerX(a) - centerX(b))
        val aligned = overlapRatio >= 0.30f || centerDistance <= max(a.width, b.width) * 0.55f
        return aligned && verticalGap(a, b) <= max(a.width, b.width) * 2
    }

    private fun verticalGap(a: TextBounds, b: TextBounds): Int =
        max(0, max(a.top, b.top) - min(a.bottom, b.bottom))

    private fun sameParagraph(a: TextBounds, b: TextBounds, imageWidth: Int): Boolean {
        val verticalGap = b.top - a.bottom
        val allowedGap = max(24f, max(a.height, b.height) * 1.65f).toInt()
        if (verticalGap > allowedGap || verticalGap < -max(a.height, b.height)) return false
        val horizontalOverlap = max(0, min(a.right, b.right) - max(a.left, b.left))
        val overlapRatio = horizontalOverlap.toFloat() / min(a.width, b.width).coerceAtLeast(1)
        val horizontalGap = max(0, max(a.left, b.left) - min(a.right, b.right))
        return overlapRatio >= 0.12f || horizontalGap <= imageWidth * 0.12f
    }

    private fun centerX(bounds: TextBounds): Float = (bounds.left + bounds.right) / 2f
    private fun centerY(bounds: TextBounds): Float = (bounds.top + bounds.bottom) / 2f

    private fun union(bounds: List<TextBounds>): TextBounds {
        require(bounds.isNotEmpty())
        return TextBounds(
            left = bounds.minOf { it.left },
            top = bounds.minOf { it.top },
            right = bounds.maxOf { it.right },
            bottom = bounds.maxOf { it.bottom },
        )
    }
}
