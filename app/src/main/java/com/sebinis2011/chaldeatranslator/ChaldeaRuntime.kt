package com.sebinis2011.chaldeatranslator

import android.app.ActivityManager
import android.content.Context
import com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine

/**
 * One process-wide native engine shared by the activity and the floating
 * translator service. This avoids loading a second copy of a multi-GB GGUF.
 */
object ChaldeaRuntime {
    @Volatile
    private var threads: Int = ChaldeaPrefs.DEFAULT_THREADS

    @Volatile
    private var contextSize: Int = 2048

    /**
     * Lee el ajuste de hilos guardado. Debe invocarse en onCreate, antes de la
     * primera lectura de [engine], porque el número de hilos se fija al cargar
     * el modelo nativo.
     */
    fun applyPreferences(context: Context) {
        val lowRam = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
            ?.isLowRamDevice == true
        threads = if (lowRam) 1 else ChaldeaPrefs.effectiveThreads(context)
        contextSize = if (lowRam) 1024 else 2048
    }

    val engine: LlamaCppEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LlamaCppEngine(contextSize = contextSize, threads = threads)
    }
}
