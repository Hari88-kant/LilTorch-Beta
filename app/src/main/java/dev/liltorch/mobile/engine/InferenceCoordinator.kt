package dev.liltorch.mobile.engine

import dev.liltorch.mobile.data.local.BenchmarkDao
import dev.liltorch.mobile.data.local.BenchmarkEntity
import dev.liltorch.mobile.data.local.ModelDao
import dev.liltorch.mobile.data.preferences.SettingsStore
import dev.liltorch.mobile.domain.model.BackendValidationResult
import dev.liltorch.mobile.domain.model.BenchmarkRun
import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.CorrectnessPromptResult
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.model.HardwareProfile
import dev.liltorch.mobile.domain.model.MessageRole
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.SamplingSettings
import dev.liltorch.mobile.domain.runtime.AdaptiveRuntime
import dev.liltorch.mobile.domain.runtime.BackendPolicy
import dev.liltorch.mobile.domain.runtime.CorrectnessValidator
import dev.liltorch.mobile.domain.runtime.EngineLoadState
import dev.liltorch.mobile.domain.runtime.EngineStreamEvent
import dev.liltorch.mobile.domain.runtime.InferenceEngine
import dev.liltorch.mobile.monitor.ThermalAction
import dev.liltorch.mobile.monitor.ThermalBatteryMonitor
import dev.liltorch.mobile.monitor.ThermalPolicyController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class LoadUiState(
    val isLoading: Boolean = false,
    val progress: Float = 0f,
    val message: String = "",
    val error: String? = null,
    val activeState: EngineLoadState = EngineLoadState()
)

/**
 * Coordinates model loading, memory pressure rejection, fallback chain retries,
 * thermal-guarded correctness validation, and benchmark recording across all screens.
 */
class InferenceCoordinator(
    private val engine: InferenceEngine,
    private val adaptiveRuntime: AdaptiveRuntime,
    private val settingsStore: SettingsStore,
    private val modelDao: ModelDao,
    private val benchmarkDao: BenchmarkDao,
    private val telemetryMonitor: ThermalBatteryMonitor,
    private val hardwareFlow: StateFlow<HardwareProfile?>,
    private val validationFlow: StateFlow<Map<ExecutionBackend, BackendValidationResult>>,
    private val onRecordValidation: (BackendValidationResult) -> Unit
) {
    private val _loadState = MutableStateFlow(LoadUiState(activeState = engine.currentState()))
    val loadState: StateFlow<LoadUiState> = _loadState.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _lastRationale = MutableStateFlow("Awaiting model load")
    val lastRationale: StateFlow<String> = _lastRationale.asStateFlow()

    fun setGenerating(active: Boolean) {
        _isGenerating.value = active
    }

    suspend fun loadModelAdaptive(
        model: ModelRecord,
        preferredBackend: ExecutionBackend? = null
    ): Result<EngineLoadState> {
        val settings = settingsStore.current()
        val telemetry = telemetryMonitor.refresh()
        val hw = hardwareFlow.value

        val memCheck = adaptiveRuntime.checkMemoryForModel(
            model = model,
            availableRamBytes = telemetry.availableRamBytes,
            contextSize = settings.contextLength,
            useMmap = settings.useMmap
        )
        if (!memCheck.canLoad) {
            val msg = memCheck.warning ?: "Insufficient memory to load ${model.displayName}."
            _loadState.update { it.copy(isLoading = false, error = msg) }
            return Result.failure(IllegalStateException(msg))
        }

        val measuredMap = benchmarkDao.getMeasuredRuns()
            .filter { !it.isReferenceTermux && it.correctnessPassed }
            .groupBy { runCatching { ExecutionBackend.valueOf(it.backend) }.getOrNull() }
            .mapNotNull { (k, v) -> k?.let { it to v.maxOf { r -> r.tokensPerSecond } } }
            .toMap()

        val decision = adaptiveRuntime.selectExecutionConfig(
            settings = settings,
            hardware = hw,
            telemetry = telemetry,
            model = model,
            validationResults = validationFlow.value,
            measuredTpsByBackend = measuredMap,
            isGeneratingNow = _isGenerating.value,
            currentActiveConfig = engine.currentState().config
        )

        val chain = if (preferredBackend != null) {
            listOf(preferredBackend) + decision.fallbackChain.filterNot { it == preferredBackend }
        } else {
            decision.fallbackChain
        }

        _loadState.update { it.copy(isLoading = true, progress = 0.05f, message = "Checking memory and backends...", error = null) }

        var lastError: Throwable? = null
        for ((idx, backend) in chain.withIndex()) {
            val config = BackendPolicy.configFor(
                backend = backend,
                mode = settings.performanceMode,
                settings = settings,
                effectiveContextSize = decision.config.contextSize,
                reason = if (idx == 0) decision.rationale else "Fallback to ${backend.displayName}"
            )
            _lastRationale.value = config.reason
            val result = engine.loadModel(model, config) { p, msg ->
                _loadState.update { it.copy(isLoading = true, progress = p, message = "[${backend.shortLabel}] $msg") }
            }
            if (result.isSuccess) {
                val loaded = result.getOrThrow()
                settingsStore.update { it.copy(activeModelId = model.id) }
                _loadState.value = LoadUiState(
                    isLoading = false,
                    progress = 1f,
                    message = loaded.detail,
                    error = memCheck.warning,
                    activeState = loaded
                )
                telemetryMonitor.updateRuntimeState {
                    it.copy(
                        isModelLoaded = true,
                        loadedModelName = model.displayName,
                        activeBackend = config.backend,
                        activePowerMode = if (config.backend == ExecutionBackend.NPU_HEXAGON) {
                            config.hexagonPowerMode.envValue
                        } else {
                            "${config.cpuThreads}T"
                        },
                        contextLimitTokens = config.contextSize,
                        thermalWarningMessage = memCheck.warning
                    )
                }
                return result
            } else {
                lastError = result.exceptionOrNull()
                if (idx + 1 < chain.size) {
                    _loadState.update {
                        it.copy(message = "${backend.shortLabel} unavailable; trying ${chain[idx + 1].shortLabel}...")
                    }
                }
            }
        }

        val errMsg = lastError?.message ?: "Failed to load model on all candidate backends."
        _loadState.value = LoadUiState(isLoading = false, progress = 0f, message = "", error = errMsg, activeState = engine.currentState())
        return Result.failure(IllegalStateException(errMsg))
    }

    suspend fun unloadModel() {
        engine.unloadModel()
        _loadState.update { it.copy(isLoading = false, progress = 0f, message = "Unloaded", activeState = engine.currentState()) }
        telemetryMonitor.updateRuntimeState {
            it.copy(
                isModelLoaded = false,
                loadedModelName = null,
                activeBackend = null,
                activePowerMode = "Idle"
            )
        }
    }

    suspend fun runCorrectnessSuite(
        backend: ExecutionBackend? = null,
        onProgress: (String) -> Unit = {}
    ): Result<BackendValidationResult> = runCatching {
        val settings = settingsStore.current()
        val telemetryStart = telemetryMonitor.refresh()
        val thermalGate = ThermalPolicyController.checkBenchmarkStart(telemetryStart, settings.thermalPolicy)
        if (thermalGate.action == ThermalAction.PAUSE_GENERATION) {
            error(thermalGate.reason ?: "Thermal guardrail blocked benchmark start.")
        }

        val activeModelId = settings.activeModelId ?: error("Import and select a GGUF model first.")
        val model = modelDao.getById(activeModelId)?.toDomain() ?: error("Selected model not found.")

        val targetBackend = backend ?: engine.currentState().config?.backend ?: ExecutionBackend.NPU_HEXAGON
        if (!engine.currentState().isLoaded || engine.currentState().config?.backend != targetBackend) {
            onProgress("Loading ${model.displayName} on ${targetBackend.displayName}...")
            loadModelAdaptive(model, preferredBackend = targetBackend).getOrThrow()
        }

        val config = engine.currentState().config
            ?: error("Engine config missing after model load.")

        val startTemp = telemetryStart.batteryTempC
        var maxTemp = startTemp
        val startBattery = telemetryStart.batteryPercent
        val promptResults = mutableListOf<CorrectnessPromptResult>()
        val sampling = SamplingSettings(temperature = 0.0f, topP = 1.0f, topK = 1, maxTokens = 160)

        for ((idx, prompt) in CorrectnessValidator.standardPrompts.withIndex()) {
            val nowTele = telemetryMonitor.refresh()
            if (nowTele.batteryTempC != null && (maxTemp == null || nowTele.batteryTempC > maxTemp)) {
                maxTemp = nowTele.batteryTempC
            }
            val check = ThermalPolicyController.evaluateActiveRun(
                telemetry = nowTele,
                policy = settings.thermalPolicy,
                baselineBatteryTempC = startTemp,
                isBenchmark = true
            )
            if (check.action == ThermalAction.PAUSE_GENERATION) {
                error(check.reason ?: "Stopped due to thermal policy.")
            }

            onProgress("Prompt ${idx + 1}/${CorrectnessValidator.standardPrompts.size}: ${prompt.id}")
            val userMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                conversationId = "validation",
                role = MessageRole.USER,
                content = prompt.prompt,
                createdAtMs = System.currentTimeMillis()
            )
            var responseText = ""
            var tps = 0.0
            var ttft = 0.0
            engine.streamChat(listOf(userMsg), sampling, config).collect { ev ->
                when (ev) {
                    is EngineStreamEvent.Token -> {}
                    is EngineStreamEvent.Completed -> {
                        responseText = ev.fullText
                        tps = ev.metrics.tokensPerSecond
                        ttft = ev.metrics.timeToFirstTokenMs
                    }
                    is EngineStreamEvent.Error -> error(ev.message)
                }
            }
            promptResults += CorrectnessValidator.evaluatePrompt(prompt, responseText, tps, ttft)
        }

        val summary = CorrectnessValidator.summarize(targetBackend, promptResults)
        onRecordValidation(summary)

        val endTele = telemetryMonitor.refresh()
        val avgPromptTps = 0.0
        val avgGenTps = summary.avgTokensPerSecond ?: 0.0
        val avgTtft = promptResults.map { it.ttftMs }.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: 0.0

        benchmarkDao.insert(
            BenchmarkEntity.fromDomain(
                BenchmarkRun(
                    id = UUID.randomUUID().toString(),
                    modelName = model.fileName,
                    backend = config.backend,
                    performanceMode = config.mode,
                    cpuThreads = config.cpuThreads,
                    gpuLayers = config.gpuLayers,
                    contextSize = config.contextSize,
                    flashAttention = config.flashAttention,
                    hexagonHmxDisabled = config.disableHexagonHmx,
                    hexagonPowerMode = config.hexagonPowerMode.envValue,
                    hexagonOpPoll = config.hexagonOpPoll,
                    tokensPerSecond = avgGenTps,
                    promptTokensPerSecond = avgPromptTps,
                    timeToFirstTokenMs = avgTtft,
                    generatedTokens = promptResults.sumOf { it.response.length / 4 },
                    startBatteryTempC = startTemp,
                    maxBatteryTempC = maxTemp,
                    batteryPercentStart = startBattery,
                    batteryPercentEnd = endTele.batteryPercent,
                    correctnessPassed = summary.correctnessPassed,
                    isReferenceTermux = false, // REAL measured APK run
                    notes = "Correctness ${summary.passedCount}/${summary.totalCount}",
                    timestampMs = System.currentTimeMillis()
                )
            )
        )
        summary
    }
}
