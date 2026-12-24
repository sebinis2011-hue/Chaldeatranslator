package dev.chaldea.ocr.fusion

import android.os.CancellationSignal
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrErrorCode
import dev.chaldea.ocr.OcrException
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult
import dev.chaldea.ocr.TextBounds
import dev.chaldea.ocr.TextRegion
import kotlin.math.max
import kotlin.math.min

/**
 * Fused Chaldea OCR engine: a single engine built on MeikiOCR and PaddleOCR.
 *
 * Instead of choosing one engine's whole result, both run on the same input and
 * their text regions are merged into a single unified reading. MeikiOCR is
 * purpose-built for rendered Japanese video-game text, so its line geometry is
 * kept as the base; PaddleOCR then contributes the lines MeikiOCR missed (Latin
 * UI strings, unusual layouts) and, where both describe the same box, the
 * higher-confidence reading wins. The caller therefore sees one engine with the
 * coverage of both, reporting this engine's [engineId].
 *
 * Running both engines roughly doubles OCR cost, which is the intended trade for
 * coverage. Threaded exactly like the wrapped engines: run [recognize] off the
 * main thread.
 */
class FusionOcrEngine(
    private val primary: OcrEngine,
    private val fallback: OcrEngine?,
) : OcrEngine {

    override val engineId: String = buildString {
        append("chaldea-fusion[")
        append(primary.engineId)
        if (fallback != null) {
            append('+')
            append(fallback.engineId)
        }
        append(']')
    }

    private var closed = false

    @Synchronized
    override fun recognize(
        input: OcrInput,
        options: OcrOptions,
        cancellationSignal: CancellationSignal?,
    ): OcrResult {
        if (closed) throw OcrException(OcrErrorCode.ENGINE_CLOSED, "OCR engine is closed.")

        val primaryResult = runCatching { primary.recognize(input, options, cancellationSignal) }
        val secondaryResult = fallback?.let { engine ->
            runCatching { engine.recognize(input, options, cancellationSignal) }
        }
        return fuseRegions(primaryResult, secondaryResult).fused()
    }

    private fun OcrResult.fused(): OcrResult =
        OcrResult(imageWidth, imageHeight, regions, engineId, processingTimeMillis)

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { primary.close() }
        runCatching { fallback?.close() }
    }
}

/**
 * Fusion policy, extracted so it can be unit-tested without Android plumbing.
 *
 * Both engines run independently. When both succeed their regions are merged
 * ([mergeRegions]); when only one succeeds its regions are used as-is; when both
 * fail the secondary failure is propagated (or the primary failure when there is
 * no secondary).
 */
internal fun fuseRegions(
    primary: Result<OcrResult>,
    secondary: Result<OcrResult>?,
): OcrResult {
    val primaryValue = primary.getOrNull()
    val secondaryValue = secondary?.getOrNull()
    if (primaryValue == null && secondaryValue == null) {
        // Prefer the secondary failure so a caller sees the engine that ran last,
        // falling back to the primary failure when no secondary is configured.
        secondary?.getOrThrow()
        return primary.getOrThrow()
    }
    if (primaryValue == null) return secondaryValue!!
    if (secondaryValue == null) return primaryValue
    return mergeRegions(primaryValue, secondaryValue)
}

/**
 * Merges the secondary regions into the primary result.
 *
 * Primary regions form the base (they carry the geometry the Japanese game text
 * detector produced). Each secondary region is added unless it overlaps an
 * existing region; on overlap the better reading is kept ([isBetterReading]).
 * Regions are then ordered top-to-bottom, left-to-right.
 */
private fun mergeRegions(primary: OcrResult, secondary: OcrResult): OcrResult {
    val merged = ArrayList(primary.regions)
    secondary.regions.forEach { candidate ->
        if (candidate.text.isBlank()) return@forEach
        val duplicateIndex = merged.indexOfFirst { isDuplicate(it, candidate) }
        if (duplicateIndex < 0) {
            merged += candidate
        } else if (isBetterReading(candidate, merged[duplicateIndex])) {
            merged[duplicateIndex] = candidate
        }
    }
    val ordered = merged.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
    return OcrResult(
        imageWidth = primary.imageWidth,
        imageHeight = primary.imageHeight,
        regions = ordered,
        engineId = primary.engineId,
    )
}

/** Two regions describe the same text when they overlap most of the smaller one. */
private fun isDuplicate(a: TextRegion, b: TextRegion): Boolean =
    overlapOverSmaller(a.bounds, b.bounds) >= DUPLICATE_OVERLAP_FRACTION

private fun overlapOverSmaller(a: TextBounds, b: TextBounds): Float {
    val left = max(a.left, b.left)
    val top = max(a.top, b.top)
    val right = min(a.right, b.right)
    val bottom = min(a.bottom, b.bottom)
    if (right <= left || bottom <= top) return 0f
    val intersection = (right - left).toLong() * (bottom - top).toLong()
    val smaller = min(area(a), area(b))
    if (smaller <= 0L) return 0f
    return intersection.toFloat() / smaller.toFloat()
}

private fun area(bounds: TextBounds): Long = bounds.width.toLong() * bounds.height.toLong()

/**
 * Decides which engine's reading of the same box is kept.
 *
 * The two engines are specialists: MeikiOCR (primary) for Japanese, PaddleOCR
 * (secondary) for Latin. So the box is first classified by script:
 *
 *  - The readings disagree on the script: the CJK reading wins, because MeikiOCR
 *    sees Japanese while a "Latin" reading of a Japanese box is PaddleOCR
 *    misreading glyphs (and MeikiOCR does not invent CJK out of Latin text).
 *  - Both readings are Latin: the one that kept its word boundaries wins, since
 *    MeikiOCR is tuned for Japanese (no inter-word spaces) and glues English
 *    words together, while PaddleOCR is space-aware.
 *  - Otherwise the higher confidence wins, breaking ties toward the primary.
 */
private fun isBetterReading(candidate: TextRegion, existing: TextRegion): Boolean {
    val candidateCjk = hasCjk(candidate.text)
    val existingCjk = hasCjk(existing.text)
    if (candidateCjk != existingCjk) return candidateCjk
    // Space awareness only helps Latin: Japanese uses no inter-word spaces, so a
    // spaced Japanese reading is a defect, not a win. CJK pairs therefore fall
    // through to confidence (ties keep the primary).
    if (!candidateCjk && spaceAwareReadingWins(candidate, existing)) return true
    val candidateScore = candidate.confidence ?: -1f
    val existingScore = existing.confidence ?: -1f
    return candidateScore > existingScore
}

private fun spaceAwareReadingWins(candidate: TextRegion, existing: TextRegion): Boolean {
    if (candidate.text.isBlank() || existing.text.isBlank()) return false
    return !existing.text.contains(' ') && candidate.text.contains(' ')
}

private fun hasCjk(text: String): Boolean =
    text.any { it in '\u3040'..'\u30ff' || it in '\u3400'..'\u9fff' }

private const val DUPLICATE_OVERLAP_FRACTION = 0.6f
