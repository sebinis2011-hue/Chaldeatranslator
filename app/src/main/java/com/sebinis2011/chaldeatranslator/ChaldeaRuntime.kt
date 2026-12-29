package com.sebinis2011.chaldeatranslator

import android.content.Context
import com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine

/**
 * One process-wide native engine shared by the activity and the floating
 * translator service. This avoids loading a second copy of a multi-GB GGUF.
 */
object ChaldeaRuntime {
    /**
     * Contexto de la ventana de inferencia. Se mantiene en 2048 para todos los
     * equipos: reducirlo en dispositivos de poca RAM truncaba las respuestas
     * largas (el prompt incluye instrucciones y terminología), lo que degradaba
     * la traducción. La memoria se protege liberando el OCR antes de mapear el
     * GGUF, no recortando el contexto.
     */
    private const val CONTEXT_SIZE = 2048

    @Volatile
    private var threads: Int = ChaldeaPrefs.DEFAULT_THREADS

    /**
     * Lee el ajuste de hilos guardado. Debe invocarse en onCreate, antes de la
     * primera lectura de [engine], porque el número de hilos se fija al cargar
     * el modelo nativo. No se fuerza un número bajo en equipos de poca RAM: la
     * detección de núcleos grandes de [ChaldeaPrefs.effectiveThreads] ya evita
     * los núcleos lentos sin sacrificar velocidad.
     */
    fun applyPreferences(context: Context) {
        threads = ChaldeaPrefs.effectiveThreads(context)
    }

    val engine: LlamaCppEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LlamaCppEngine(contextSize = CONTEXT_SIZE, threads = threads)
    }
}
