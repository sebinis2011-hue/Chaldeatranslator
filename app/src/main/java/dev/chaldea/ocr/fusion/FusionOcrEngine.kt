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

/**
 * Unified Chaldea OCR engine.
 *
 * Instead of picking one engine's whole result (the old Meiki-first / Paddle-as-
 * fallback pattern), this engine merges the two engines **region by region** so
 * the strengths of both survive in a single output:
 *
 *  - MeikiOCR is the Japanese specialist (horizontal + vertical game text), but
 *    it drops the spaces between English words, misreads Latin letters, caps
 *    detection at [MEIKI_BOX_CAP] lines and wraps a line at ~48 characters.
 *  - PaddleOCR keeps the spaces between English words and detects rotated and
 *    crowded text that MeikiOCR misses, but is weaker on long vertical Japanese.
 *
 * A second pass is only paid when the primary result looks unreliable (empty,
 * Latin-only, at the detection cap or holding a near-limit line). When both
 * engines run, their regions are matched by bounding-box overlap and the best
 * reading of each line is kept; secondary-only lines recover text the primary
 * missed.
 *
 * [OcrOptions.preferAccurateRecognition] forces the second pass on every frame:
 * the secondary engine then always runs and its regions are always fused. This
 * measures better on stylized chapter art (where the primary silently drops or
 * misreads a line) at roughly the cost of a second full OCR pass, so it is kept
 * opt-in instead of the default.
 *
 * Run [recognize] off the main thread; an in-flight ONNX Runtime call cannot be
 * interrupted. Callers must not call [recognize] concurrently or [close] during
 * recognition.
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

        val started = System.nanoTime()
        // MeikiOCR is tuned for Japanese. When the user explicitly selects an
        // English source, skip the wasted first pass and read straight with the
        // multilingual engine.
        if (options.languageTags.any(::isEnglishLanguage) && fallback != null) {
            val direct = fallback.recognize(input, options, cancellationSignal)
            return direct.rebadged(started)
        }

        val primaryResult = runCatching { primary.recognize(input, options, cancellationSignal) }
        val secondaryProvider: (() -> Result<OcrResult>)? = fallback?.let { engine ->
            { runCatching { engine.recognize(input, options, cancellationSignal) } }
        }
        val resolved = resolveFusion(
            primaryResult,
            secondaryProvider,
            engineId,
            forceSecondary = options.preferAccurateRecognition,
        )
        return resolved.rebadged(started)
    }

    /** Reports the fusion as the producing engine while preserving the regions. */
    private fun OcrResult.rebadged(startedNanos: Long): OcrResult = OcrResult(
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        regions = regions,
        engineId = this@FusionOcrEngine.engineId,
        // Whole fusion, so the cost of a second pass shows up in diagnostics.
        processingTimeMillis = (System.nanoTime() - startedNanos) / 1_000_000L,
    )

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
 * The secondary engine is consulted lazily (via [recognizeSecondary], only when
 * [needsSecondaryOpinion] is true) and, when it runs, its region list is fused
 * with the primary's by [fuseRegions]. If the primary is already trustworthy the
 * secondary is never run, unless [forceSecondary] is set (accuracy-first mode),
 * in which case the secondary always runs and is always fused.
 *
 * Failure handling mirrors the wrapped engines: the secondary's cancellation is
 * always propagated; if both engines fail the secondary failure is thrown; a lone
 * successful engine is returned even when it found no text.
 */
internal fun resolveFusion(
    primary: Result<OcrResult>,
    recognizeSecondary: (() -> Result<OcrResult>)?,
    engineId: String,
    forceSecondary: Boolean = false,
): OcrResult {
    val primaryValue = primary.getOrNull()
    if (primaryValue != null && !forceSecondary && !needsSecondaryOpinion(primaryValue)) {
        return primaryValue.withEngineId(engineId)
    }
    if (recognizeSecondary == null) return primary.getOrThrow().withEngineId(engineId)

    val secondary = recognizeSecondary()
    (secondary.exceptionOrNull() as? OcrException)
        ?.takeIf { it.code == OcrErrorCode.CANCELLED }
        ?.let { throw it }
    val secondaryValue = secondary.getOrNull()
    return when {
        primaryValue != null && secondaryValue != null ->
            fuseResults(primaryValue, secondaryValue, engineId)
        primaryValue != null -> primaryValue.withEngineId(engineId)
        secondaryValue != null -> secondaryValue.withEngineId(engineId)
        else -> primary.getOrElse { secondary.getOrThrow() }
    }
}

/**
 * Whether the primary result is unreliable enough to justify a second OCR pass.
 *
 * Documented MeikiOCR weaknesses that a second opinion can repair:
 *  - no recognizable text at all;
 *  - Latin-only output (the spaces between English words are dropped and letters
 *    are misread, while the multilingual engine keeps them);
 *  - the detection cap is reached ([MEIKI_BOX_CAP] boxes), so a line may have
 *    been dropped;
 *  - a line reaches the ~48-character wrap limit, so it may be truncated.
 *
 * A Japanese dialogue that stays inside these limits (the common case in FGO)
 * never triggers the second pass.
 */
internal fun needsSecondaryOpinion(result: OcrResult): Boolean {
    val regions = result.regions
    if (regions.none { it.text.isNotBlank() }) return true
    if (regions.size >= MEIKI_BOX_CAP) return true
    if (regions.any { it.text.hasLatinLetter() } && regions.none { it.text.hasJapanese() }) return true
    return regions.any { region -> region.text.count { !it.isWhitespace() } >= MEIKI_LINE_SOFT_LIMIT }
}

/** Fuses two engines' results, attributing the output to [engineId]. */
internal fun fuseResults(primary: OcrResult, secondary: OcrResult, engineId: String): OcrResult =
    OcrResult(
        imageWidth = primary.imageWidth,
        imageHeight = primary.imageHeight,
        regions = fuseRegions(primary.regions, secondary.regions),
        engineId = engineId,
        processingTimeMillis = null,
    )

/**
 * Region-level merge of the primary and secondary readings.
 *
 * Each primary line is matched to the secondary line with the greatest bounding
 * box overlap and the better reading wins (see [chooseRegion]). Secondary lines
 * that match nothing recover text the primary missed, unless they are noise (a
 * single character) or duplicate a primary line. The result keeps reading order
 * (top to bottom, then left to right).
 */
internal fun fuseRegions(
    primaryRegions: List<TextRegion>,
    secondaryRegions: List<TextRegion>,
): List<TextRegion> {
    if (secondaryRegions.isEmpty()) return primaryRegions
    val consumed = BooleanArray(secondaryRegions.size)
    val merged = ArrayList<TextRegion>(primaryRegions.size + 4)

    for (primary in primaryRegions) {
        val match = bestMatch(primary.bounds, secondaryRegions, consumed)
        if (match < 0) {
            if (primary.text.isNotBlank()) merged += primary
            continue
        }
        consumed[match] = true
        val chosen = chooseRegion(primary, secondaryRegions[match])
        if (chosen.text.isNotBlank()) merged += chosen
    }

    secondaryRegions.forEachIndexed { index, secondary ->
        if (consumed[index] || secondary.text.isBlank()) return@forEachIndexed
        if (letterCount(secondary.text) < MIN_RECOVERABLE_LETTERS) return@forEachIndexed
        if (bestMatch(secondary.bounds, primaryRegions, null) >= 0) return@forEachIndexed
        merged += secondary
    }

    return merged.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
}

/**
 * Picks the better reading of two overlapping lines.
 *
 *  - Only one side read Japanese: that side wins (MeikiOCR is the JP specialist,
 *    PaddleOCR recovers Japanese the primary missed).
 *  - Both read Japanese: the primary wins because it is tuned for it, unless the
 *    primary line sits at the wrap limit and the secondary read more (the primary
 *    truncated the line).
 *  - Neither read Japanese: the secondary (space-aware) wins, but only if it did
 *    not lose most of the letters the primary had seen.
 */
private fun chooseRegion(primary: TextRegion, secondary: TextRegion): TextRegion {
    val primaryText = primary.text
    val secondaryText = secondary.text
    if (secondaryText.isBlank()) return primary
    if (primaryText.isBlank()) return secondary
    val primaryJa = primaryText.hasJapanese()
    val secondaryJa = secondaryText.hasJapanese()
    return when {
        primaryJa && !secondaryJa -> primary
        !primaryJa && secondaryJa -> if (keepsEnoughLetters(secondaryText, primaryText)) secondary else primary
        primaryJa && secondaryJa -> {
            val truncated = primaryText.count { !it.isWhitespace() } >= MEIKI_LINE_SOFT_LIMIT &&
                secondaryText.count { !it.isWhitespace() } > primaryText.count { !it.isWhitespace() }
            if (truncated) secondary else primary
        }
        else -> if (keepsEnoughLetters(secondaryText, primaryText)) secondary else primary
    }
}

/** Index of the unused candidate whose box overlaps [bounds] the most, or -1. */
private fun bestMatch(
    bounds: TextBounds,
    candidates: List<TextRegion>,
    consumed: BooleanArray?,
): Int {
    var bestIndex = -1
    var bestScore = MATCH_OVERLAP
    candidates.forEachIndexed { index, region ->
        if (consumed != null && consumed[index]) return@forEachIndexed
        val score = overlapRatio(bounds, region.bounds)
        if (score >= bestScore) {
            bestScore = score
            bestIndex = index
        }
    }
    return bestIndex
}

/** Intersection over the smaller box, so a contained line counts as a full match. */
private fun overlapRatio(a: TextBounds, b: TextBounds): Float {
    val left = maxOf(a.left, b.left)
    val top = maxOf(a.top, b.top)
    val right = minOf(a.right, b.right)
    val bottom = minOf(a.bottom, b.bottom)
    if (right <= left || bottom <= top) return 0f
    val intersection = (right - left).toLong() * (bottom - top).toLong()
    val smaller = minOf(area(a), area(b)).toLong()
    return intersection.toFloat() / smaller.toFloat()
}

private fun area(bounds: TextBounds): Long =
    (bounds.right - bounds.left).toLong() * (bounds.bottom - bounds.top).toLong()

private fun keepsEnoughLetters(candidate: String, reference: String): Boolean =
    letterCount(candidate) * 2 >= letterCount(reference)

private fun letterCount(text: String): Int = text.count { it.isLatinLetter() || it.isJapanese() }

private fun OcrResult.withEngineId(id: String): OcrResult =
    if (engineId == id) this else OcrResult(imageWidth, imageHeight, regions, id, processingTimeMillis)

internal fun isEnglishLanguage(tag: String): Boolean =
    tag.substringBefore('-').equals("en", ignoreCase = true)

private fun String.hasLatinLetter(): Boolean = any { it.isLatinLetter() }

private fun String.hasJapanese(): Boolean = any { it.isJapanese() }

private fun Char.isLatinLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

private fun Char.isJapanese(): Boolean =
    this in '\u3041'..'\u3096' || // hiragana
        this in '\u30A1'..'\u30FA' || // katakana, without the middle dot
        this in '\u3400'..'\u9FFF' || // CJK ideographs
        this in '\uFF66'..'\uFF9D' // halfwidth katakana

/** MeikiOCR detection cap: hitting it risks a dropped line. */
internal const val MEIKI_BOX_CAP = 64

/** MeikiOCR wraps a line at ~48 characters; approaching it risks truncation. */
internal const val MEIKI_LINE_SOFT_LIMIT = 45

/** Minimum bounding-box overlap for two lines to be considered the same line. */
private const val MATCH_OVERLAP = 0.3f

/** A one-character secondary-only line is treated as noise, not recovered text. */
private const val MIN_RECOVERABLE_LETTERS = 2
