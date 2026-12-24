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
 * Fused Chaldea OCR engine: MeikiOCR and PaddleOCR combined into a single reader.
 *
 * Instead of choosing one engine over the other, both engines run over the same frame
 * and their output is merged into one [OcrResult]. MeikiOCR is purpose-built for rendered
 * Japanese video-game text (its detector and recognizer handle kana/kanji and vertical
 * lines well), while the PaddleOCR recognizer preserves word spacing and Latin/UI strings
 * that MeikiOCR sometimes drops. For every detected line the fusion keeps the stronger
 * reading, and any line only one engine found is still reported, so the merged result has
 * the strengths of both engines and covers the gaps of each.
 *
 * The merge is a pure function ([mergeOcrResults]) so it can be exercised by JVM unit
 * tests without the Android/ONNX plumbing. The fused result reports this engine's
 * [engineId]. Threaded exactly like the wrapped engines: run [recognize] off the main
 * thread. Because both engines run every frame, latency is the sum of the two; callers
 * that only need one engine can pass a null [secondary].
 */
class FusionOcrEngine(
    private val primary: OcrEngine,
    private val secondary: OcrEngine?,
) : OcrEngine {

    override val engineId: String = buildString {
        append("chaldea-fusion[")
        append(primary.engineId)
        if (secondary != null) {
            append('+')
            append(secondary.engineId)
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
        // A cancellation is not a per-engine failure: never mask it by running on.
        primaryResult.exceptionOrNull()?.let { throwIfFusedCancelled(it) }

        val secondaryResult: Result<OcrResult>? = secondary?.let { engine ->
            runCatching { engine.recognize(input, options, cancellationSignal) }
        }
        secondaryResult?.exceptionOrNull()?.let { throwIfFusedCancelled(it) }

        val fused = mergeOcrResults(primaryResult, secondaryResult, engineId)
        if (fused.regions.size <= options.maxRegions) return fused
        return OcrResult(
            imageWidth = fused.imageWidth,
            imageHeight = fused.imageHeight,
            regions = fused.regions.take(options.maxRegions),
            engineId = fused.engineId,
            processingTimeMillis = fused.processingTimeMillis,
        )
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { primary.close() }
        runCatching { secondary?.close() }
    }

    private fun throwIfFusedCancelled(error: Throwable) {
        if (error is OcrException && error.code == OcrErrorCode.CANCELLED) throw error
    }
}

/**
 * Fusion policy, extracted so it can be unit-tested without Android plumbing.
 *
 * Both engines are given the same input. The merged result unions the lines only one
 * engine found and, for a line detected by both, keeps the stronger reading (see
 * [isBetterReading]). If only one engine succeeded, its result is used as-is; if both
 * failed, the secondary failure is propagated (matching the previous behaviour).
 */
internal fun mergeOcrResults(
    primary: Result<OcrResult>,
    secondary: Result<OcrResult>?,
    fusedEngineId: String,
): OcrResult {
    val primaryValue = primary.getOrNull()
    val secondaryValue = secondary?.getOrNull()

    if (primaryValue == null && secondaryValue == null) {
        throw secondary?.exceptionOrNull() ?: primary.exceptionOrNull()
            ?: IllegalStateException("Both OCR engines failed without reporting an exception.")
    }
    if (primaryValue == null) return secondaryValue!!.withEngineId(fusedEngineId)
    if (secondaryValue == null) return primaryValue.withEngineId(fusedEngineId)

    val merged = mergeRegions(primaryValue.regions, secondaryValue.regions)
    val time = listOfNotNull(primaryValue.processingTimeMillis, secondaryValue.processingTimeMillis)
        .maxOrNull()
    return OcrResult(
        imageWidth = primaryValue.imageWidth,
        imageHeight = primaryValue.imageHeight,
        regions = merged,
        engineId = fusedEngineId,
        processingTimeMillis = time,
    )
}

/**
 * Unions [primaryRegions] with the non-blank [secondaryRegions]. A secondary region that
 * overlaps an existing region (see [overlaps]) only replaces it when it is a stronger
 * reading; otherwise it is kept as an additional line. The returned list is sorted
 * top-to-bottom, left-to-right.
 */
internal fun mergeRegions(
    primaryRegions: List<TextRegion>,
    secondaryRegions: List<TextRegion>,
): List<TextRegion> {
    val merged = ArrayList<TextRegion>(primaryRegions)
    secondaryRegions.forEach { candidate ->
        if (candidate.text.isBlank()) return@forEach
        val overlapIndex = merged.indexOfFirst { overlaps(it.bounds, candidate.bounds) }
        when {
            overlapIndex < 0 -> merged.add(candidate)
            isBetterReading(candidate, merged[overlapIndex]) -> merged[overlapIndex] = candidate
        }
    }
    merged.sortWith(compareBy({ it.bounds.top }, { it.bounds.left }))
    return merged
}

private fun OcrResult.withEngineId(id: String): OcrResult =
    OcrResult(imageWidth, imageHeight, regions, id, processingTimeMillis)

/** Minimum overlap (intersection over the smaller box) that counts as the same line. */
private const val OVERLAP_RATIO = 0.5

/** Confidence margin required before one engine's reading is considered clearly better. */
private const val CONFIDENCE_EPSILON = 0.05f

private fun overlaps(a: TextBounds, b: TextBounds): Boolean {
    val left = maxOf(a.left, b.left)
    val top = maxOf(a.top, b.top)
    val right = minOf(a.right, b.right)
    val bottom = minOf(a.bottom, b.bottom)
    if (right <= left || bottom <= top) return false
    val intersection = (right - left).toLong() * (bottom - top).toLong()
    val smallerArea = minOf(a.width.toLong() * a.height, b.width.toLong() * b.height)
    return smallerArea > 0L && intersection.toDouble() / smallerArea.toDouble() >= OVERLAP_RATIO
}

/**
 * True when [candidate] (a reading from the secondary engine) should replace [incumbent]
 * (the primary engine's reading) for the same detected line.
 *
 * Rules, in order:
 * 1. A non-blank reading beats a blank one.
 * 2. A clearly higher confidence wins.
 * 3. On comparable confidence, a reading that preserves word spacing wins for Latin text
 *    (MeikiOCR drops spaces PaddleOCR keeps).
 * 4. Otherwise the longer, more informative reading wins; ties keep the primary engine.
 */
internal fun isBetterReading(candidate: TextRegion, incumbent: TextRegion): Boolean {
    if (incumbent.text.isBlank()) return candidate.text.isNotBlank()
    if (candidate.text.isBlank()) return false

    val candidateConfidence = candidate.confidence ?: 0f
    val incumbentConfidence = incumbent.confidence ?: 0f
    if (candidateConfidence > incumbentConfidence + CONFIDENCE_EPSILON) return true
    if (incumbentConfidence > candidateConfidence + CONFIDENCE_EPSILON) return false

    val incumbentSpaced = incumbent.text.contains(' ')
    val candidateSpaced = candidate.text.contains(' ')
    if (incumbentSpaced != candidateSpaced &&
        isLatinDominant(incumbent.text) && isLatinDominant(candidate.text)
    ) {
        return candidateSpaced
    }
    return candidate.text.length > incumbent.text.length
}

private fun isLatinDominant(text: String): Boolean {
    val letters = text.count { it.isLetter() }
    if (letters == 0) return false
    val latinLetters = text.count { it.isLetter() && it.code < 0x2E80 }
    return latinLetters * 2 >= letters
}
