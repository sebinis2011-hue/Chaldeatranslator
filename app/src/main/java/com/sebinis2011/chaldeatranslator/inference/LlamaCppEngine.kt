package com.sebinis2011.chaldeatranslator.inference

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Single-model llama.cpp JNI engine.
 *
 * All JNI access is serialized and dispatched off the UI thread. Translation
 * and optional assistant review reuse this loaded model sequentially.
 */
class LlamaCppEngine(
    private val contextSize: Int = 2048,
    private val threads: Int = 4
) : InferenceEngine {
    private val mutex = Mutex()

    @Volatile
    private var loaded = false

    @Volatile
    private var backendInfo: String = "llama.cpp · CPU"

    init {
        require(contextSize in 512..8192) { "El contexto debe estar entre 512 y 8192 tokens." }
        require(threads in 1..8) { "El número de hilos debe estar entre 1 y 8." }
        System.loadLibrary("chaldea-llama")
    }

    override suspend fun loadModel(modelFile: File) = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(modelFile.exists() && modelFile.isFile && modelFile.canRead()) {
                "No se puede leer el archivo GGUF: ${modelFile.absolutePath}"
            }
            check(!loaded) { "Ya hay un modelo cargado. Descárgalo antes de cargar otro." }
            backendInfo = nativeLoadModel(modelFile.absolutePath, contextSize, threads)
            loaded = true
        }
    }

    override suspend fun translate(prompt: String, maxTokens: Int): String =
        translateDetailed(prompt, maxTokens).text

    override suspend fun translateDetailed(
        prompt: String,
        maxTokens: Int
    ): NativePayloadCodec.GenerationResult = withContext(Dispatchers.IO) {
        require(prompt.isNotBlank()) { "El prompt está vacío." }
        require(maxTokens in 1..2048) { "El límite de generación no es válido." }
        mutex.withLock {
            check(loaded) { "Primero debes cargar un modelo GGUF." }
            NativePayloadCodec.decode(nativeGenerate(prompt, maxTokens))
        }
    }

    override suspend fun cancel() = withContext(Dispatchers.IO) {
        // Cooperative cancellation: the native generation loop checks the flag
        // once per sampled token and returns a CANCELED result. Safe to call
        // while an inference is active; nativeCancelRequest is lock-free.
        nativeCancelRequest()
    }

    override suspend fun unloadModel() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (loaded) {
                nativeUnloadModel()
                loaded = false
                backendInfo = "llama.cpp · CPU · Sin modelo"
            }
        }
    }

    override fun runtimeInfo() = RuntimeInfo(
        backend = backendInfo,
        modelLoaded = loaded,
        architecture = "GGUF / llama.cpp",
        detail = "Inferencia local JNI · contexto $contextSize · $threads hilos"
    )

    private external fun nativeLoadModel(path: String, contextSize: Int, threads: Int): String
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeCancelRequest()
    private external fun nativeUnloadModel()
}
