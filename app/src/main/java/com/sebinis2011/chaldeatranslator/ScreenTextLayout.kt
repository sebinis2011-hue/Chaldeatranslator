package com.sebinis2011.chaldeatranslator

/**
 * Deterministic, engine-independent reading order and conservative line grouping
 * for OCR rectangles. Coordinates are in the original screenshot pixel space.
 */
internal enum class ScreenReadingDirection {
    HORIZONTAL,
    VERTICAL,
}

internal fun orderAndGroupScreenBlocks(
    blocks: List<FingerprintBlock>,
    direction: ScreenReadingDirection = ScreenReadingDirection.HORIZONTAL,
): List<FingerprintBlock> {
    if (blocks.size < 2) return blocks.toList()

    if (direction == ScreenReadingDirection.VERTICAL) {
        // Japanese vertical columns are read from right to left, top to bottom.
        val columns = mutableListOf<MutableList<FingerprintBlock>>()
        blocks.sortedBy { it.left }.forEach { block ->
            val center = (block.left + block.right) / 2f
            val matching = columns.minByOrNull { column ->
                kotlin.math.abs(center - column.map { (it.left + it.right) / 2f }.average())
            }
            if (matching != null && horizontalOverlapRatio(block, matching.first()) >= 0.35f) {
                matching += block
            } else {
                columns += mutableListOf(block)
            }
        }
        return columns
            .sortedByDescending { column -> column.map { (it.left + it.right) / 2f }.average() }
            .flatMap { column -> column.sortedBy { it.top } }
    }

    val rows = mutableListOf<MutableList<FingerprintBlock>>()
    blocks.sortedWith(compareBy<FingerprintBlock> { it.top }.thenBy { it.left }).forEach { block ->
        val row = rows
            .map { candidate -> candidate to verticalOverlapRatio(block, candidate.first()) }
            .filter { (_, overlap) -> overlap >= 0.45f }
            .maxByOrNull { (_, overlap) -> overlap }
            ?.first
        if (row == null) rows += mutableListOf(block) else row += block
    }

    return rows
        .sortedBy { row -> row.minOf { it.top } }
        .flatMap { row -> mergeNearbySameLineBlocks(row.sortedBy { it.left }) }
}

private fun mergeNearbySameLineBlocks(
    row: List<FingerprintBlock>,
): List<FingerprintBlock> {
    if (row.size < 2) return row

    val merged = mutableListOf<FingerprintBlock>()
    var current = row.first()
    for (next in row.drop(1)) {
        val gap = next.left - current.right
        val lineHeight = minOf(current.bottom - current.top, next.bottom - next.top)
        val sameLine = verticalOverlapRatio(current, next) >= 0.45f
        val closeEnough = gap <= maxOf(12, (lineHeight * 0.75f).toInt())
        if (sameLine && closeEnough) {
            val separator = if (needsLatinSeparator(current.text, next.text)) " " else ""
            current = FingerprintBlock(
                text = current.text + separator + next.text,
                left = minOf(current.left, next.left),
                top = minOf(current.top, next.top),
                right = maxOf(current.right, next.right),
                bottom = maxOf(current.bottom, next.bottom),
            )
        } else {
            merged += current
            current = next
        }
    }
    merged += current
    return merged
}

private fun needsLatinSeparator(left: String, right: String): Boolean {
    val last = left.lastOrNull() ?: return false
    val first = right.firstOrNull() ?: return false
    return (last.isLetterOrDigit() && last.code < 128) &&
        (first.isLetterOrDigit() && first.code < 128)
}

private fun verticalOverlapRatio(a: FingerprintBlock, b: FingerprintBlock): Float {
    val overlap = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0)
    val denominator = minOf(a.bottom - a.top, b.bottom - b.top).coerceAtLeast(1)
    return overlap.toFloat() / denominator
}

private fun horizontalOverlapRatio(a: FingerprintBlock, b: FingerprintBlock): Float {
    val overlap = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0)
    val denominator = minOf(a.right - a.left, b.right - b.left).coerceAtLeast(1)
    return overlap.toFloat() / denominator
}
