package com.sebinis2011.chaldeatranslator.ocr

import dev.chaldea.ocr.OcrEngine
import dev.chaldea.ocr.OcrInput
import dev.chaldea.ocr.OcrOptions
import dev.chaldea.ocr.OcrResult

/**
 * Small policy wrapper around already-created OCR adapters.
 *
 * The caller owns engine creation and lifecycle. The fallback is invoked only
 * when the primary throws or returns no usable text; normal frames therefore
 * pay for one OCR pass, not every installed engine.
 */
class OcrEngineRouter(
    private val primary: OcrEngine,
    private val fallback: OcrEngine? = null,
) {
    fun recognize(input: OcrInput, options: OcrOptions = OcrOptions()): RoutedOcrResult {
        var primaryFailure: Exception? = null
        try {
            val result = primary.recognize(input, options)
            if (result.regions.any { it.text.isNotBlank() }) {
                return RoutedOcrResult(result, usedFallback = false, primaryFailure = null)
            }
        } catch (error: Exception) {
            primaryFailure = error
        }

        val alternate = fallback ?: run {
            if (primaryFailure != null) throw primaryFailure
            throw IllegalStateException("El OCR principal no reconoció texto y no hay respaldo configurado.")
        }
        val fallbackResult = alternate.recognize(input, options)
        return RoutedOcrResult(fallbackResult, usedFallback = true, primaryFailure = primaryFailure)
    }
}

data class RoutedOcrResult(
    val result: OcrResult,
    val usedFallback: Boolean,
    val primaryFailure: Exception?,
)
