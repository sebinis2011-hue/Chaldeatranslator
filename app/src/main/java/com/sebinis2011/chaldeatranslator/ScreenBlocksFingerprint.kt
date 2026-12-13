package com.sebinis2011.chaldeatranslator

/**
 * Primitive geometry snapshot used to identify a stable screen scene.
 * Coordinates are normalized against the captured frame.
 */
internal data class FingerprintBlock(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

internal fun screenBlocksFingerprint(
    blocks: List<FingerprintBlock>,
    screenWidth: Int,
    screenHeight: Int,
): String {
    if (blocks.isEmpty()) return ""
    val width = screenWidth.coerceAtLeast(1)
    val height = screenHeight.coerceAtLeast(1)

    fun normalize(value: Int, extent: Int): Int =
        ((value.toLong().coerceIn(0L, extent.toLong()) * 10_000L) / extent).toInt()

    return blocks.joinToString("\n") { block ->
        val geometry = listOf(
            normalize(block.left, width),
            normalize(block.top, height),
            normalize(block.right, width),
            normalize(block.bottom, height),
        ).joinToString(",")
        "$geometry|${block.text}"
    }
}
