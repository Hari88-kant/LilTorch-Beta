package dev.liltorch.mobile.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class VerificationStatus {
    UNVERIFIED,
    VERIFIED_MATCH,
    COMPUTED_ONLY,
    MISMATCH,
    FAILED
}

@Serializable
data class ModelRecord(
    val id: String,
    val displayName: String,
    val fileName: String,
    val localPath: String,
    val format: String = "GGUF",
    val sizeBytes: Long,
    val sha256: String? = null,
    val expectedSha256: String? = null,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED,
    val architecture: String? = null,
    val parameterCountLabel: String? = null,
    val quantization: String? = null,
    val trainedContextLength: Int? = null,
    val ggufVersion: Int? = null,
    val tensorCount: Long? = null,
    val chatTemplateHint: String? = null,
    val importedAtMs: Long
) {
    val sizeGiB: Double get() = sizeBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    val estimatedMinRamBytes: Long get() = (sizeBytes * 1.35).toLong() + (256L * 1024L * 1024L)
}

@Serializable
enum class MessageRole {
    SYSTEM,
    USER,
    ASSISTANT
}

@Serializable
data class GenerationMetrics(
    val tokensPerSecond: Double = 0.0,
    val promptTokensPerSecond: Double = 0.0,
    val timeToFirstTokenMs: Double = 0.0,
    val promptTokens: Int = 0,
    val cachedPromptTokens: Int = 0,
    val generatedTokens: Int = 0,
    val contextUsedTokens: Int = 0,
    val contextLimitTokens: Int = 1024,
    val backendUsed: String = "",
    val powerModeUsed: String = "",
    val citations: List<String> = emptyList(),
    val retrievalEngine: String? = null,
    val usedOcrMode: Boolean = false
)

@Serializable
data class ChatMessage(
    val id: String,
    val conversationId: String,
    val role: MessageRole,
    val content: String,
    val createdAtMs: Long,
    val isStreaming: Boolean = false,
    val isError: Boolean = false,
    val metrics: GenerationMetrics? = null,
    val attachments: List<ChatAttachment> = emptyList()
)

@Serializable
data class Conversation(
    val id: String,
    val title: String,
    val modelId: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
data class BenchmarkRun(
    val id: String,
    val modelName: String,
    val backend: ExecutionBackend,
    val performanceMode: PerformanceMode,
    val cpuThreads: Int,
    val gpuLayers: Int,
    val contextSize: Int,
    val flashAttention: Boolean,
    val hexagonHmxDisabled: Boolean,
    val hexagonPowerMode: String,
    val hexagonOpPoll: Int,
    val tokensPerSecond: Double,
    val promptTokensPerSecond: Double,
    val timeToFirstTokenMs: Double,
    val generatedTokens: Int,
    val startBatteryTempC: Float?,
    val maxBatteryTempC: Float?,
    val batteryPercentStart: Int?,
    val batteryPercentEnd: Int?,
    val correctnessPassed: Boolean,
    val isReferenceTermux: Boolean,
    val notes: String = "",
    val timestampMs: Long
)

@Serializable
data class TelemetrySnapshot(
    val timestampMs: Long = System.currentTimeMillis(),
    val availableRamBytes: Long = 0L,
    val totalRamBytes: Long = 0L,
    val appUsedRamBytes: Long = 0L,
    val batteryTempC: Float? = null, // Real BatteryManager temperature; never fabricated
    val batteryPercent: Int? = null,
    val isCharging: Boolean = false,
    val thermalStatusCode: Int? = null, // PowerManager.getCurrentThermalStatus (API 29+)
    val thermalStatusLabel: String = "Unavailable",
    val cpuTempC: Float? = null, // Explicitly null when unreadable without root
    val npuTempC: Float? = null, // Explicitly null when unreadable without root
    val activeBackend: ExecutionBackend? = null,
    val activePowerMode: String = "Idle",
    val isModelLoaded: Boolean = false,
    val loadedModelName: String? = null,
    val contextUsedTokens: Int = 0,
    val contextLimitTokens: Int = 1024,
    val lastTps: Double = 0.0,
    val lastPromptTps: Double = 0.0,
    val lastTtftMs: Double = 0.0,
    val thermalWarningMessage: String? = null
)

@Serializable
data class HardwareProfile(
    val manufacturer: String,
    val model: String,
    val device: String,
    val androidVersion: String,
    val sdkInt: Int,
    val socModel: String,
    val hardwareBoard: String,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val cpuCores: Int,
    val cpuMaxFreqMhz: List<Int>,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val totalStorageBytes: Long,
    val availableStorageBytes: Long,
    val gpuRendererLabel: String,
    val openClLibraryPresent: Boolean,
    val cdsprpcLibraryPresent: Boolean,
    val adsprpcNodePresent: Boolean,
    val packagedServerPresent: Boolean,
    val hexagonHtpLibPresent: Boolean,
    val isPrimaryTargetDevice: Boolean,
    val nativeDirPath: String
)

@Serializable
data class BackendValidationResult(
    val backend: ExecutionBackend,
    val attempted: Boolean,
    val initialized: Boolean,
    val correctnessPassed: Boolean,
    val passedCount: Int,
    val totalCount: Int,
    val avgTokensPerSecond: Double? = null,
    val corruptionDetected: Boolean = false,
    val details: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
data class CorrectnessPrompt(
    val id: String,
    val prompt: String,
    val expectedDescription: String,
    val requiredSubstrings: List<String> = emptyList(),
    val minSentences: Int = 0,
    val maxSentences: Int = 0
)

@Serializable
data class CorrectnessPromptResult(
    val promptId: String,
    val prompt: String,
    val response: String,
    val passed: Boolean,
    val reason: String,
    val corruptionDetected: Boolean,
    val tokensPerSecond: Double,
    val ttftMs: Double
)
