package dev.liltorch.mobile.engine

import android.content.Context
import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.model.GenerationMetrics
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.SamplingSettings
import dev.liltorch.mobile.domain.runtime.ContextBudgetManager
import dev.liltorch.mobile.domain.runtime.EngineLoadState
import dev.liltorch.mobile.domain.runtime.EngineStreamEvent
import dev.liltorch.mobile.domain.runtime.InferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * In-process JNI engine corresponding to `app/src/main/cpp/liltorch_jni.cpp`.
 * Automatically active when built with `-Pliltorch.enableJniBuild=true` and the llama.cpp
 * source tree mounted at `app/src/main/cpp/llama.cpp`.
 */
class LlamaJniEngine(
    private val context: Context
) : InferenceEngine {

    override val engineName: String = "llama.cpp JNI (in-process)"

    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("liltorch_jni")
        nativeIsAvailable()
    }.getOrDefault(false)

    private val cancelFlag = AtomicBoolean(false)
    private val stateRef = AtomicReference(EngineLoadState(engineKind = engineName))

    interface TokenCallback {
        fun onToken(piece: String): Boolean
        fun onMetrics(
            promptTokens: Int,
            promptTps: Double,
            generatedTokens: Int,
            genTps: Double,
            ttftMs: Double
        )
    }

    private external fun nativeIsAvailable(): Boolean
    private external fun nativeConfigureEnv(
        libDir: String,
        disableHmx: Boolean,
        powerMode: String,
        opPoll: Int
    )
    private external fun nativeListBackends(): String
    private external fun nativeLoadModel(
        modelPath: String,
        deviceName: String,
        nGpuLayers: Int,
        ctxSize: Int,
        nThreads: Int,
        flashAttn: Boolean,
        useMmap: Boolean
    ): Boolean
    private external fun nativeUnload()
    private external fun nativeCancel()
    private external fun nativeGenerate(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        callback: TokenCallback
    ): Int

    override fun isBinaryAvailable(): Boolean = libraryLoaded

    override suspend fun listAvailableDevices(): List<String> = withContext(Dispatchers.IO) {
        if (!libraryLoaded) return@withContext emptyList()
        nativeListBackends().split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }

    override suspend fun loadModel(
        model: ModelRecord,
        config: ExecutionConfig,
        onProgress: (Float, String) -> Unit
    ): Result<EngineLoadState> = withContext(Dispatchers.IO) {
        runCatching {
            check(libraryLoaded) { "In-process JNI library is not linked in this build." }
            onProgress(0.2f, "Configuring Hexagon environment...")
            nativeConfigureEnv(
                libDir = context.applicationInfo.nativeLibraryDir.orEmpty(),
                disableHmx = config.disableHexagonHmx,
                powerMode = config.hexagonPowerMode.envValue,
                opPoll = config.hexagonOpPoll
            )
            onProgress(0.5f, "Loading model via llama.cpp JNI...")
            val ok = nativeLoadModel(
                modelPath = model.localPath,
                deviceName = config.backend.llamaDeviceArg,
                nGpuLayers = config.gpuLayers,
                ctxSize = config.contextSize,
                nThreads = config.cpuThreads,
                flashAttn = config.flashAttention,
                useMmap = config.useMmap
            )
            if (!ok) error("nativeLoadModel returned false for ${model.fileName}")
            val state = EngineLoadState(
                isLoaded = true,
                modelId = model.id,
                modelName = model.displayName,
                config = config,
                engineKind = engineName,
                detail = "Loaded in-process (${config.backend.shortLabel})"
            )
            stateRef.set(state)
            onProgress(1f, "Ready")
            state
        }
    }

    override suspend fun unloadModel() {
        withContext(Dispatchers.IO) {
            if (libraryLoaded) nativeUnload()
            stateRef.set(EngineLoadState(engineKind = engineName, detail = "Unloaded"))
        }
    }

    override fun streamChat(
        messages: List<ChatMessage>,
        sampling: SamplingSettings,
        config: ExecutionConfig
    ): Flow<EngineStreamEvent> = callbackFlow {
        if (!libraryLoaded) {
            trySend(EngineStreamEvent.Error("JNI engine unavailable."))
            close()
            return@callbackFlow
        }
        cancelFlag.set(false)
        val prompt = ContextBudgetManager.formatQwenChatMl(sampling.systemPrompt, messages)
        val sb = StringBuilder()
        var metrics = GenerationMetrics(
            backendUsed = config.backend.shortLabel,
            powerModeUsed = config.hexagonPowerMode.envValue,
            contextLimitTokens = config.contextSize
        )

        val res = nativeGenerate(
            prompt = prompt,
            maxTokens = sampling.maxTokens,
            temperature = sampling.temperature,
            topP = sampling.topP,
            topK = sampling.topK,
            repeatPenalty = sampling.repeatPenalty,
            callback = object : TokenCallback {
                override fun onToken(piece: String): Boolean {
                    if (cancelFlag.get()) return false
                    sb.append(piece)
                    trySend(EngineStreamEvent.Token(piece))
                    return true
                }

                override fun onMetrics(
                    promptTokens: Int,
                    promptTps: Double,
                    generatedTokens: Int,
                    genTps: Double,
                    ttftMs: Double
                ) {
                    metrics = GenerationMetrics(
                        tokensPerSecond = genTps,
                        promptTokensPerSecond = promptTps,
                        timeToFirstTokenMs = ttftMs,
                        promptTokens = promptTokens,
                        generatedTokens = generatedTokens,
                        contextUsedTokens = promptTokens + generatedTokens,
                        contextLimitTokens = config.contextSize,
                        backendUsed = config.backend.shortLabel,
                        powerModeUsed = config.hexagonPowerMode.envValue
                    )
                }
            }
        )

        if (res < 0 && !cancelFlag.get()) {
            trySend(EngineStreamEvent.Error("JNI generation failed (code $res)."))
        } else {
            trySend(EngineStreamEvent.Completed(sb.toString(), metrics))
        }
        close()
        awaitClose { cancelGeneration() }
    }.flowOn(Dispatchers.IO)

    override fun cancelGeneration() {
        cancelFlag.set(true)
        if (libraryLoaded) nativeCancel()
    }

    override fun currentState(): EngineLoadState = stateRef.get()
}
