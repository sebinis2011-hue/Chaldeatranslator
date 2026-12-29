package dev.chaldea.ocr.fusion

import android.os.CancellationSignal
import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrErrorCode
import dev.chaldea.ocr.OcrException
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult

/**
 * Fused Chaldea OCR engine: MeikiOCR first, PaddleOCR as a secondary opinion.
 *
 * The MeikiOCR models are purpose-built for rendered Japanese video-game text, so the
 * primary engine handles the common case. When the primary returns no recognizable
 * text (or fails outright), the secondary engine is consulted before giving up. It is
 * also consulted when the primary read something that does not look like natural
 * Japanese: Latin letters (MeikiOCR has no documented English support and drops
 * spaces) or Han ideographs without the kana a Japanese read would carry — the
 * Chinese FGO client, which MeikiOCR mangles because it only knows Japanese.
 *
 * Both engines receive the same input; the fused result reports this engine's
 * [engineId] so callers can attribute output to the fusion. Threaded exactly like the
 * wrapped engines: run [recognize] off the main thread.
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
        // MeikiOCR is tuned for Japanese. When the user explicitly selects the
        // English/NA source, bypass it and send the frame straight to the
        // multilingual Paddle reader instead of wasting a full first pass.
        if (options.languageTags.any(::isEnglishLanguage) && fallback != null) {
            val direct = fallback.recognize(input, options, cancellationSignal)
            return OcrResult(
                imageWidth = direct.imageWidth,
                imageHeight = direct.imageHeight,
                regions = direct.regions,
                engineId = engineId,
                processingTimeMillis = (System.nanoTime() - started) / 1_000_000L,
            )
        }
        val primaryResult = runCatching { primary.recognize(input, options, cancellationSignal) }
        val secondaryProvider: (() -> Result<OcrResult>)? = fallback?.let { engine ->
            { runCatching { engine.recognize(input, options, cancellationSignal) } }
        }
        val chosen = selectFusedResult(primaryResult, secondaryProvider)
        return OcrResult(
            imageWidth = chosen.imageWidth,
            imageHeight = chosen.imageHeight,
            regions = chosen.regions,
            engineId = engineId,
            // Whole fusion, so the cost of a second pass shows up in diagnostics.
            processingTimeMillis = (System.nanoTime() - started) / 1_000_000L,
        )
    }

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
 * MeikiOCR is a Japanese specialist, so it wins only when it actually read
 * natural Japanese (kana in a plausible proportion). The secondary engine is
 * consulted lazily (via [recognizeSecondary], only when needed) in the other cases:
 *  - the primary failed or found no text: the secondary is used when it found text;
 *  - the primary read CJK ideographs that do not look Japanese — i.e. Chinese (no
 *    kana) or a kanji-only fragment — or only Latin text: the secondary is used
 *    unless it lost most of the characters the primary had seen, in which case the
 *    primary result is kept.
 *
 * If neither found text, whatever succeeded is kept; if both failed, the secondary
 * failure is propagated. A cancellation of the secondary pass is always propagated.
 */
internal fun selectFusedResult(
    primary: Result<OcrResult>,
    recognizeSecondary: (() -> Result<OcrResult>)?,
): OcrResult {
    val primaryValue = primary.getOrNull()
    val primaryIsTrustedJapanese = primaryValue != null && primaryValue.looksJapanese()
    if (primaryValue != null && primaryValue.hasRecognizedText() && primaryIsTrustedJapanese) {
        return primaryValue
    }
    if (recognizeSecondary == null) return primary.getOrThrow()

    val secondary = recognizeSecondary()
    (secondary.exceptionOrNull() as? OcrException)
        ?.takeIf { it.code == OcrErrorCode.CANCELLED }
        ?.let { throw it }
    val secondaryValue = secondary.getOrNull()
    if (primaryValue != null && primaryValue.hasRecognizedText()) {
        // The primary read text but no Japanese kana: Han ideographs only (the
        // Chinese client, which MeikiOCR shreds) or Latin. Prefer the
        // multilingual PaddleOCR reader unless it clearly dropped content.
        val keepsEnoughText = secondaryValue != null &&
            secondaryValue.letterCount() * 2 >= primaryValue.letterCount()
        return if (secondaryValue != null && keepsEnoughText) secondaryValue else primaryValue
    }
    if (secondaryValue != null && secondaryValue.hasRecognizedText()) return secondaryValue

    primaryValue?.let { return it }
    secondaryValue?.let { return it }
    return primary.getOrElse { secondary.getOrThrow() }
}

internal fun isEnglishLanguage(tag: String): Boolean =
    tag.substringBefore('-').equals("en", ignoreCase = true)

private fun OcrResult.hasRecognizedText(): Boolean = regions.any { it.text.isNotBlank() }

/**
 * Whether the primary read looks like natural Japanese rather than Chinese.
 *
 * MeikiOCR is a Japanese specialist; a Chinese (CN/TW client) read has no kana,
 * and Meiki merely hallucinates the odd kana inside it. Trusting Meiki whenever
 * it read a Han ideograph overwrote correct Chinese with mangled Japanese, so it
 * is trusted only when the read carries at least two kana and kana are at least
 * half as frequent as the ideographs. Otherwise the multilingual PaddleOCR pass
 * is consulted.
 */
private fun OcrResult.looksJapanese(): Boolean {
    val kana = kanaCount()
    return kana >= 2 && kana * 2 >= ideographCount()
}

private fun OcrResult.kanaCount(): Int =
    regions.sumOf { region -> region.text.count(::isKana) }

private fun OcrResult.ideographCount(): Int =
    regions.sumOf { region -> region.text.count(::isIdeograph) }

private fun OcrResult.letterCount(): Int =
    regions.sumOf { region -> region.text.count { isLatinLetter(it) || isJapanese(it) } }

private fun isLatinLetter(char: Char): Boolean = char in 'a'..'z' || char in 'A'..'Z'

/** Kana: hiragana, katakana (without the middle dot) and halfwidth katakana. */
private fun isKana(char: Char): Boolean =
    char in '\u3041'..'\u3096' || // hiragana
        char in '\u30A1'..'\u30FA' || // katakana, without the middle dot
        char in '\uFF66'..'\uFF9D' // halfwidth katakana

/** Han ideographs, shared by Japanese kanji and Chinese characters. */
private fun isIdeograph(char: Char): Boolean = char in '\u3400'..'\u9FFF'

private fun isJapanese(char: Char): Boolean = isKana(char) || isIdeograph(char)
