package dev.liltorch.mobile.domain.model

import kotlinx.serialization.Serializable

/**
 * Supported inference execution backends in LilTorch Adaptive Runtime.
 */
@Serializable
enum class ExecutionBackend(
    val displayName: String,
    val llamaDeviceArg: String,
    val shortLabel: String
) {
    CPU(
        displayName = "CPU (ARM64 NEON)",
        llamaDeviceArg = "none",
        shortLabel = "CPU"
    ),
    GPU_OPENCL(
        displayName = "GPU (Adreno OpenCL)",
        llamaDeviceArg = "GPUOpenCL",
        shortLabel = "GPU"
    ),
    NPU_HEXAGON(
        displayName = "NPU (Hexagon HTP0)",
        llamaDeviceArg = "HTP0",
        shortLabel = "NPU"
    ),
    HYBRID(
        displayName = "Hybrid (NPU + GPU)",
        llamaDeviceArg = "HTP0,GPUOpenCL",
        shortLabel = "Hybrid"
    )
}

/**
 * User-selectable performance profiles. None use `burst` / max clocks by default.
 */
@Serializable
enum class PerformanceMode(
    val title: String,
    val subtitle: String,
    val shortTag: String
) {
    ADAPTIVE(
        title = "Adaptive",
        subtitle = "Automatically selects the best validated backend for RAM, battery, and thermals.",
        shortTag = "Auto"
    ),
    BATTERY_SAVER(
        title = "Battery Saver",
        subtitle = "Conservative power profile with shorter context budget and low host CPU usage.",
        shortTag = "Eco"
    ),
    EFFICIENCY(
        title = "Efficiency",
        subtitle = "Hexagon HTP0 low_balanced, 2 CPU threads, poll 0, Flash Attention on, HMX off.",
        shortTag = "NPU Low"
    ),
    PERFORMANCE(
        title = "Performance",
        subtitle = "Hexagon HTP0 balanced, 2 CPU threads, poll 0, Flash Attention on, HMX off.",
        shortTag = "NPU Bal"
    ),
    COMPATIBILITY(
        title = "Compatibility",
        subtitle = "Validated CPU fallback when accelerators are unavailable or fail validation.",
        shortTag = "CPU"
    )
}

@Serializable
enum class HexagonPowerMode(val envValue: String, val label: String) {
    LOW_POWER_SAVER("low_power_saver", "low_power_saver"),
    POWER_SAVER("power_saver", "power_saver"),
    HIGH_POWER_SAVER("high_power_saver", "high_power_saver"),
    LOW_BALANCED("low_balanced", "low_balanced"),
    BALANCED("balanced", "balanced"),
    HIGH_PERFORMANCE("high_performance", "high_performance"),
    SUSTAINED_HIGH_PERFORMANCE("sustained_high_performance", "sustained_high_performance")
    // `burst` is intentionally omitted from default user profiles to prevent thermal spikes.
}

/**
 * Resolved runtime configuration passed to llama-server or JNI engine.
 */
@Serializable
data class ExecutionConfig(
    val backend: ExecutionBackend,
    val mode: PerformanceMode,
    val cpuThreads: Int,
    val gpuLayers: Int,
    val contextSize: Int,
    val flashAttention: Boolean,
    val disableHexagonHmx: Boolean,
    val hexagonPowerMode: HexagonPowerMode,
    val hexagonOpPoll: Int,
    val useMmap: Boolean,
    val promptCacheEnabled: Boolean,
    val kvCacheTypeK: String = "f16",
    val kvCacheTypeV: String = "f16",
    val batchSize: Int = 256,
    val reason: String = ""
)

@Serializable
enum class ThemeMode(val label: String) {
    OLED_DARK("OLED Dark"),
    CHARCOAL_DARK("Charcoal"),
    LIGHT("Light"),
    SYSTEM("System")
}

@Serializable
data class SamplingSettings(
    val temperature: Float = 0.6f,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.1f,
    val maxTokens: Int = 512,
    val systemPrompt: String = "You are LilTorch, a concise, accurate, privacy-first offline AI assistant running locally on-device."
)

/**
 * Conservative experimental app-level thermal guardrails.
 * These are NOT guaranteed hardware safety thresholds and never bypass Android thermal protections.
 */
@Serializable
data class ThermalPolicy(
    val enabled: Boolean = true,
    val maxStartBatteryTempC: Float = 38.0f,
    val pauseBatteryTempC: Float = 42.0f,
    val maxTempRiseC: Float = 3.0f,
    val warnThermalStatusLevel: Int = 2, // PowerManager.THERMAL_STATUS_MODERATE
    val pauseThermalStatusLevel: Int = 3, // PowerManager.THERMAL_STATUS_SEVERE (or moderate during benchmark)
    val benchmarkStopOnModerateThermal: Boolean = true,
    val lowBatteryPausePercent: Int = 15,
    val reduceWorkloadBelowPercent: Int = 25,
    val stopOnBackground: Boolean = true
)

@Serializable
data class AppSettings(
    val onboardingCompleted: Boolean = false,
    val activeModelId: String? = null,
    val performanceMode: PerformanceMode = PerformanceMode.ADAPTIVE,
    val contextLength: Int = 1024, // Conservative validated initial default
    val idleUnloadMinutes: Int = 5,
    val useMmap: Boolean = true,
    val promptCacheEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.OLED_DARK,
    val reducedMotionOverride: Boolean = false,
    val sampling: SamplingSettings = SamplingSettings(),
    val thermalPolicy: ThermalPolicy = ThermalPolicy(),
    val attachments: AttachmentSettings = AttachmentSettings(),
    // Advanced overrides (only applied when user explicitly enables custom mode)
    val advancedOverrideEnabled: Boolean = false,
    val customCpuThreads: Int = 2,
    val customGpuLayers: Int = 99,
    val customFlashAttention: Boolean = true,
    val customDisableHmx: Boolean = true,
    val customOpPoll: Int = 0,
    val customPowerMode: HexagonPowerMode = HexagonPowerMode.LOW_BALANCED
)
