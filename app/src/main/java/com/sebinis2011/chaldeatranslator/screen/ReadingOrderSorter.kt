package com.sebinis2011.chaldeatranslator.screen

/**
 * Deterministic reading order for OCR blocks on a game screen.
 *
 * FGO mixes two layouts:
 * - horizontal dialogue lines: rows read top to bottom, left to right;
 * - vertical Japanese runs (tategaki, letter/card UI): columns read right to
 *   left, top to bottom inside each column.
 *
 * The previous service sort (top then left) interleaved vertical columns that
 * share the same top edge and broke the [[OCR_NNN]] batch order for vertical
 * text (issue #13, finding 5). Engines do not expose a writing direction:
 * ordering is resolved here, engine-independent.
 */
object ReadingOrderSorter {

    /** A block is treated as a vertical run when it is clearly taller than wide. */
    private const val VERTICAL_ASPECT = 1.6

    /** Minimum number of separated vertical runs before column mode applies. */
    private const val MIN_VERTICAL_RUNS = 2

    /** Fraction of the median row height used to group blocks into one row. */
    private const val ROW_TOLERANCE_FRACTION = 0.5

    fun <T> sort(items: List<T>, box: (T) -> IntBox): List<T> {
        if (items.size <= 1) return items
        val vertical = items.filter { isVerticalRun(box(it)) }
        val horizontal = items.filterNot { isVerticalRun(box(it)) }
        val centers = vertical.map { box(it).centerX }.distinct()
        val narrowest = vertical.map { box(it).width }.minOrNull() ?: 0
        val separated = centers.size >= MIN_VERTICAL_RUNS && centers.sorted()
            .zipWithNext()
            .any { (current, next) -> next - current > narrowest }
        return if (separated) {
            sortByColumns(vertical, box) + sortByRows(horizontal, box)
        } else {
            sortByRows(items, box)
        }
    }

    /** Vertical Japanese text (tategaki) is read right to left. */
    private fun <T> sortByColumns(items: List<T>, box: (T) -> IntBox): List<T> =
        items.sortedByDescending { box(it).centerX }

    private fun <T> sortByRows(items: List<T>, box: (T) -> IntBox): List<T> {
        val ordered = items.sortedBy { box(it).top }
        val rows = mutableListOf<MutableList<T>>()
        for (item in ordered) {
            val row = rows.lastOrNull { belongsToRow(it, item, box) }
            if (row == null) rows.add(mutableListOf(item)) else row.add(item)
        }
        return rows.map { it.sortedBy { block -> box(block).left } }.flatten()
    }

    private fun <T> belongsToRow(row: List<T>, item: T, box: (T) -> IntBox): Boolean {
        val top = row.minOf { box(it).top }
        val bottom = row.maxOf { box(it).bottom }
        val medianHeight = row.map { box(it).height }.sorted()[row.size / 2]
        val tolerance = (medianHeight * ROW_TOLERANCE_FRACTION).toInt()
        return box(item).centerY in (top - tolerance) until (bottom + tolerance)
    }

    private fun isVerticalRun(box: IntBox): Boolean =
        box.width > 0 && box.height >= VERTICAL_ASPECT * box.width
}
