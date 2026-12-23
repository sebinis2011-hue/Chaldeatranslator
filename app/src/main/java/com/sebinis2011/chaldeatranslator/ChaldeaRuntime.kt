package com.sebinis2011.chaldeatranslator

import android.content.Context
import com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine

/**
 * One process-wide native engine shared by the activity and the floating
 * translator service. This avoids loading a second copy of a multi-GB GGUF.
 */
object ChaldeaRuntime {
    @Volatile
    private var threads: Int = ChaldeaPrefs.DEFAULT_THREADS

    /**
     * Lee el ajuste de hilos guardado. Debe invocarse en onCreate, antes de la
     * primera lectura de [engine], porque el número de hilos se fija al cargar
     * el modelo nativo.
     */
    fun applyPreferences(context: Context) {
        threads = ChaldeaPrefs.effectiveThreads(context)
    }

    val engine: LlamaCppEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LlamaCppEngine(threads = threads)
    }
}
