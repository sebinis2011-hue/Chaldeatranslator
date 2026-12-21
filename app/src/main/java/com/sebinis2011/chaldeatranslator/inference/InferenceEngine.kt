package com.sebinis2011.chaldeatranslator.inference

import java.io.File

/**
 * Stable Kotlin boundary for the llama.cpp JNI adapter.
 * Implementations must run inference off the main thread and serialize access
 * to the single native model/context.
 */
interface InferenceEngine {
    suspend fun loadModel(modelFile: File)
    suspend fun translate(prompt: String, maxTokens: Int): String

    /**
     * Like [translate] but exposes the native result status so callers can
     * distinguish a complete generation from one truncated at the token limit
     * or canceled mid-flight (issue #13, finding 4). Implementations that do
     * not track status return [NativePayloadCodec.GenerationStatus.LEGACY].
     */
    suspend fun translateDetailed(prompt: String, maxTokens: Int): NativePayloadCodec.GenerationResult =
        NativePayloadCodec.GenerationResult(
            text = translate(prompt, maxTokens),
            status = NativePayloadCodec.GenerationStatus.LEGACY,
        )

    suspend fun cancel()
    suspend fun unloadModel()
    fun runtimeInfo(): RuntimeInfo
}

data class RuntimeInfo(
    val backend: String,
    val modelLoaded: Boolean,
    val architecture: String? = null,
    val detail: String? = null
)
