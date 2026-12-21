package com.sebinis2011.chaldeatranslator

import android.content.Context
import com.sebinis2011.chaldeatranslator.inference.GgufHeaderValidator
import com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine
import com.sebinis2011.chaldeatranslator.inference.ModelSelectionStore
import com.sebinis2011.chaldeatranslator.translation.TranslationModelSpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One process-wide native engine and one active model/context for the whole app. */
object ChaldeaRuntime {
    val engine: LlamaCppEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LlamaCppEngine()
    }

    private val modelSwitchMutex = Mutex()
    @Volatile private var activeModelId: String? = null

    suspend fun activateModel(context: Context, spec: TranslationModelSpec) {
        modelSwitchMutex.withLock {
            val store = ModelSelectionStore(context)
            val file = store.modelFile(spec)
            require(file.isFile && file.canRead()) {
                "Importa primero el archivo GGUF de ${spec.displayName}."
            }
            GgufHeaderValidator.validate(file)

            if (activeModelId == spec.id.value && engine.runtimeInfo().modelLoaded) return
            if (engine.runtimeInfo().modelLoaded) {
                engine.unloadModel()
                activeModelId = null
            }
            try {
                engine.loadModel(file)
                activeModelId = spec.id.value
            } catch (error: Exception) {
                activeModelId = null
                throw error
            }
        }
    }

    suspend fun unloadActiveModel() {
        modelSwitchMutex.withLock {
            if (engine.runtimeInfo().modelLoaded) engine.unloadModel()
            activeModelId = null
        }
    }
}
