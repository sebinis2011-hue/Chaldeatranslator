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

    override suspend fun loadModel(modelFile: File) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                require(modelFile.exists() && modelFile.isFile && modelFile.canRead()) {
                    "No se puede leer el archivo GGUF: ${modelFile.absolutePath}"
                }
                check(cpuSupportsDotProduct()) {
                    "Este procesador no admite las instrucciones (dotprod) que necesita esta versión."
                }
                check(!loaded) { "Ya hay un modelo cargado. Descárgalo antes de cargar otro." }
                backendInfo = nativeLoadModel(
                    modelFile.absolutePath,
                    contextSize,
                    threads,
                    com.sebinis2011.chaldeatranslator.translation.ModelCatalog.requiresChatTemplate(modelFile.name),
                )
                loaded = true
                // La primera inferencia tras mapear el GGUF es la que paga el
                // page-in de los pesos (el modelo se abre con mmap) y la
                // inicialización del grafo y del KV-cache. Sin esto, la primera
                // traducción de una tanda hereda ese coste y tarda decenas de
                // segundos más que las siguientes. Una generación trivial lo
                // absorbe aquí, al cargar el modelo, en vez de en la primera
                // captura real.
                runCatching { nativeGenerate(WARMUP_PROMPT, WARMUP_TOKENS) }
            }
        }
    }

    override suspend fun translate(prompt: String, maxTokens: Int): String =
        withContext(Dispatchers.IO) {
            require(prompt.isNotBlank()) { "El prompt está vacío." }
            require(maxTokens in 1..2048) { "El límite de generación no es válido." }
            mutex.withLock {
                check(loaded) { "Primero debes cargar un modelo GGUF." }
                nativeGenerate(prompt, maxTokens)
            }
        }

    // Not behind the mutex: it must reach a generation that is running.
    override suspend fun cancel() = nativeSetAbort(true)

    override fun resume() = nativeSetAbort(false)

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

    private external fun nativeLoadModel(
        path: String,
        contextSize: Int,
        threads: Int,
        useChatTemplate: Boolean,
    ): String
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeUnloadModel()
    private external fun nativeSetAbort(abortGeneration: Boolean)

    private fun cpuSupportsDotProduct(): Boolean {
        if (android.os.Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a") return true
        val info = runCatching { File("/proc/cpuinfo").readText() }.getOrNull() ?: return true
        return "asimddp" in info
    }

    private companion object {
        // Prompt trivial para la generación de calentamiento; no importa su
        // contenido, solo forzar un recorrido completo del grafo.
        const val WARMUP_PROMPT = "."
        const val WARMUP_TOKENS = 1
    }
}
