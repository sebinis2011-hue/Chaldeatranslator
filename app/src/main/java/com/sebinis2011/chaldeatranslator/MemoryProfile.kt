package com.sebinis2011.chaldeatranslator

import android.app.ActivityManager
import android.content.Context

/**
 * Memory-dependent settings. Pure data + [forTotalRamMb] so it can be unit tested.
 *
 * Low-RAM devices get a smaller llama.cpp context (and batch), and a single OCR
 * engine instead of the Meiki + Paddle fusion (one fewer ONNX session in memory).
 */
data class MemoryProfile(
    val contextSize: Int,
    val singleOcrEngine: Boolean,
    val ocrThreads: Int,
) {
    companion object {
        const val LOW_RAM_MB = 3072

        fun forTotalRamMb(totalMb: Long): MemoryProfile =
            if (totalMb in 1 until LOW_RAM_MB) {
                MemoryProfile(contextSize = 1024, singleOcrEngine = true, ocrThreads = 1)
            } else {
                MemoryProfile(contextSize = 2048, singleOcrEngine = false, ocrThreads = 2)
            }

        fun detect(context: Context): MemoryProfile {
            val info = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(info)
            return forTotalRamMb(info.totalMem / (1024 * 1024))
        }
    }
}
