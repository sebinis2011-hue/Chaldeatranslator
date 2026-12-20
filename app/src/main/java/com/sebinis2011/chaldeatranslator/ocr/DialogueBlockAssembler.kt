package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import kotlin.math.max
import kotlin.math.min

/**
 * Groups OCR fragments into visual lines and dialogue paragraphs.
 * Every non-blank input region belongs to exactly one returned block.
 */
object DialogueBlockAssembler {
    data class Block(val region: TextRegion, val sourceRegions: Int)

    private data class Line(val regions: MutableList<TextRegion>) {
        val bounds: TextBounds get() = union(regions.map { it.bounds })
    }

    fun assemble(regions: List<TextRegion>, imageWidth: Int, imageHeight: Int): List<Block> {
        require(imageWidth > 0 && imageHeight > 0)
        val candidates = regions.filter { it.text.isNotBlank() }
        if (candidates.isEmpty()) return emptyList()

        val lines = mutableListOf<Line>()
        candidates.sortedWith(compareBy<TextRegion>({ centerY(it.bounds) }, { it.bounds.left }))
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
                line.regions.sortedBy { it.bounds.left }.joinToString("") { it.text.trim() }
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
            .sortedWith(compareBy({ it.region.bounds.top }, { it.region.bounds.left }))
    }

    private fun sameVisualLine(a: TextBounds, b: TextBounds): Boolean {
        val overlap = max(0, min(a.bottom, b.bottom) - max(a.top, b.top))
        val overlapRatio = overlap.toFloat() / min(a.height, b.height).coerceAtLeast(1)
        val centerDistance = kotlin.math.abs(centerY(a) - centerY(b))
        return overlapRatio >= 0.35f || centerDistance <= max(a.height, b.height) * 0.42f
    }

    private fun sameParagraph(a: TextBounds, b: TextBounds, imageWidth: Int): Boolean {
        val verticalGap = b.top - a.bottom
        val allowedGap = max(24f, max(a.height, b.height) * 1.65f).toInt()
        if (verticalGap > allowedGap || verticalGap < -max(a.height, b.height)) return false
        val horizontalOverlap = max(0, min(a.right, b.right) - max(a.left, b.left))
        val overlapRatio = horizontalOverlap.toFloat() / min(a.width, b.width).coerceAtLeast(1)
        val horizontalGap = max(0, max(a.left, b.left) - min(a.right, b.right))
        return overlapRatio >= 0.12f || horizontalGap <= imageWidth * 0.12f
    }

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
