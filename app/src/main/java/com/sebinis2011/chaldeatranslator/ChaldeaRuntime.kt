package com.sebinis2011.chaldeatranslator

import com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine

/**
 * One process-wide native engine shared by the activity and the floating
 * translator service. This avoids loading a second copy of a multi-GB GGUF.
 */
object ChaldeaRuntime {
    val engine: LlamaCppEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        // Prompt prefill and token generation are CPU-bound: use every core the
        // device exposes (llama.cpp caps this at 8) instead of a fixed 4.
        LlamaCppEngine(
            threads = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
        )
    }
}
