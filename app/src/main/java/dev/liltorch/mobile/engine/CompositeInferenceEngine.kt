package dev.liltorch.mobile.engine

import android.content.Context
import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.SamplingSettings
import dev.liltorch.mobile.domain.runtime.EngineLoadState
import dev.liltorch.mobile.domain.runtime.EngineStreamEvent
import dev.liltorch.mobile.domain.runtime.InferenceEngine
import kotlinx.coroutines.flow.Flow

/**
 * Selects the best available real inference backend:
 * 1. In-process `llama.cpp` JNI (`libliltorch_jni.so`) when compiled with llama.cpp source tree.
 * 2. Packaged `libllama_server.so` (`llama.cpp` b13630 Snapdragon) over authenticated loopback.
 *
 * Never simulates or fabricates LLM responses when binaries are missing.
 */
class CompositeInferenceEngine(context: Context) : InferenceEngine {
    private val jniEngine = LlamaJniEngine(context)
    private val serverEngine = LlamaServerEngine(context)

    private val delegate: InferenceEngine
        get() = if (jniEngine.isBinaryAvailable()) jniEngine else serverEngine

    override val engineName: String
        get() = delegate.engineName

    override fun isBinaryAvailable(): Boolean =
        jniEngine.isBinaryAvailable() || serverEngine.isBinaryAvailable()

    override suspend fun listAvailableDevices(): List<String> = delegate.listAvailableDevices()

    override suspend fun loadModel(
        model: ModelRecord,
        config: ExecutionConfig,
        onProgress: (Float, String) -> Unit
    ): Result<EngineLoadState> = delegate.loadModel(model, config, onProgress)

    override suspend fun unloadModel() = delegate.unloadModel()

    override fun streamChat(
        messages: List<ChatMessage>,
        sampling: SamplingSettings,
        config: ExecutionConfig
    ): Flow<EngineStreamEvent> = delegate.streamChat(messages, sampling, config)

    override fun cancelGeneration() = delegate.cancelGeneration()

    override fun currentState(): EngineLoadState = delegate.currentState()
}
