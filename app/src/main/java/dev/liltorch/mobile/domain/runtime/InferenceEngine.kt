package dev.liltorch.mobile.domain.runtime

import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.model.GenerationMetrics
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.SamplingSettings
import kotlinx.coroutines.flow.Flow

sealed interface EngineStreamEvent {
    data class Token(val text: String, val ttftMs: Double? = null) : EngineStreamEvent
    data class Completed(val fullText: String, val metrics: GenerationMetrics) : EngineStreamEvent
    data class Error(val message: String, val recoverable: Boolean = true) : EngineStreamEvent
}

data class EngineLoadState(
    val isLoaded: Boolean = false,
    val modelId: String? = null,
    val modelName: String? = null,
    val config: ExecutionConfig? = null,
    val engineKind: String = "Uninitialized",
    val detail: String = ""
)

/**
 * Abstraction over local inference runtimes (packaged llama-server b13630 or in-process JNI).
 */
interface InferenceEngine {
    val engineName: String

    fun isBinaryAvailable(): Boolean

    suspend fun listAvailableDevices(): List<String>

    suspend fun loadModel(
        model: ModelRecord,
        config: ExecutionConfig,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<EngineLoadState>

    suspend fun unloadModel()

    fun streamChat(
        messages: List<ChatMessage>,
        sampling: SamplingSettings,
        config: ExecutionConfig
    ): Flow<EngineStreamEvent>

    fun cancelGeneration()

    fun currentState(): EngineLoadState
}
