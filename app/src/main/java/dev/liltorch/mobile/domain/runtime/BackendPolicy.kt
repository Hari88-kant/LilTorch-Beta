package dev.liltorch.mobile.domain.runtime

import dev.liltorch.mobile.domain.model.AppSettings
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.model.HexagonPowerMode
import dev.liltorch.mobile.domain.model.PerformanceMode

/**
 * Resolves user-selectable performance modes and overrides into exact llama.cpp b13630
 * execution parameters and Hexagon environment settings.
 */
object BackendPolicy {

    const val FULL_OFFLOAD_LAYERS = 99
    const val CONSERVATIVE_DEFAULT_CONTEXT = 1024
    const val BATTERY_SAVER_CONTEXT = 512

    fun configFor(
        backend: ExecutionBackend,
        mode: PerformanceMode,
        settings: AppSettings,
        effectiveContextSize: Int = settings.contextLength,
        reason: String = ""
    ): ExecutionConfig {
        if (settings.advancedOverrideEnabled && mode != PerformanceMode.COMPATIBILITY) {
            return ExecutionConfig(
                backend = backend,
                mode = mode,
                cpuThreads = settings.customCpuThreads.coerceIn(1, 8),
                gpuLayers = if (backend == ExecutionBackend.CPU) 0 else settings.customGpuLayers.coerceIn(0, FULL_OFFLOAD_LAYERS),
                contextSize = effectiveContextSize.coerceIn(256, 8192),
                flashAttention = settings.customFlashAttention,
                disableHexagonHmx = settings.customDisableHmx,
                hexagonPowerMode = settings.customPowerMode,
                hexagonOpPoll = settings.customOpPoll.coerceIn(0, 100),
                useMmap = settings.useMmap,
                promptCacheEnabled = settings.promptCacheEnabled,
                reason = reason.ifBlank { "Advanced user override applied" }
            )
        }

        return when (mode) {
            PerformanceMode.BATTERY_SAVER -> ExecutionConfig(
                backend = backend,
                mode = mode,
                cpuThreads = 2,
                gpuLayers = if (backend == ExecutionBackend.CPU) 0 else FULL_OFFLOAD_LAYERS,
                contextSize = minOf(effectiveContextSize, BATTERY_SAVER_CONTEXT),
                flashAttention = backend == ExecutionBackend.NPU_HEXAGON || backend == ExecutionBackend.GPU_OPENCL,
                disableHexagonHmx = true,
                hexagonPowerMode = HexagonPowerMode.POWER_SAVER,
                hexagonOpPoll = 0,
                useMmap = settings.useMmap,
                promptCacheEnabled = settings.promptCacheEnabled,
                reason = reason.ifBlank { "Battery Saver: conservative power_saver profile and 512 ctx cap" }
            )

            PerformanceMode.EFFICIENCY -> ExecutionConfig(
                backend = backend,
                mode = mode,
                cpuThreads = 2,
                gpuLayers = if (backend == ExecutionBackend.CPU) 0 else FULL_OFFLOAD_LAYERS,
                contextSize = effectiveContextSize.coerceIn(256, 8192),
                flashAttention = true,
                disableHexagonHmx = true, // Critical correctness fix: GGML_HEXAGON_NHMX=0
                hexagonPowerMode = HexagonPowerMode.LOW_BALANCED,
                hexagonOpPoll = 0,
                useMmap = settings.useMmap,
                promptCacheEnabled = settings.promptCacheEnabled,
                reason = reason.ifBlank { "Efficiency: HTP0 low_balanced, 2T, poll 0, FA on, HMX off" }
            )

            PerformanceMode.PERFORMANCE -> ExecutionConfig(
                backend = backend,
                mode = mode,
                cpuThreads = 2,
                gpuLayers = if (backend == ExecutionBackend.CPU) 0 else FULL_OFFLOAD_LAYERS,
                contextSize = effectiveContextSize.coerceIn(256, 8192),
                flashAttention = true,
                disableHexagonHmx = true, // Critical correctness fix: GGML_HEXAGON_NHMX=0
                hexagonPowerMode = HexagonPowerMode.BALANCED,
                hexagonOpPoll = 0,
                useMmap = settings.useMmap,
                promptCacheEnabled = settings.promptCacheEnabled,
                reason = reason.ifBlank { "Performance: HTP0 balanced, 2T, poll 0, FA on, HMX off" }
            )

            PerformanceMode.COMPATIBILITY -> ExecutionConfig(
                backend = ExecutionBackend.CPU,
                mode = mode,
                cpuThreads = 4, // Reference: 4T beat 2T/6T/8T on SM7675 CPU
                gpuLayers = 0,
                contextSize = minOf(effectiveContextSize, 2048),
                flashAttention = false,
                disableHexagonHmx = true,
                hexagonPowerMode = HexagonPowerMode.LOW_BALANCED,
                hexagonOpPoll = 0,
                useMmap = settings.useMmap,
                promptCacheEnabled = settings.promptCacheEnabled,
                reason = reason.ifBlank { "Compatibility: validated CPU-only execution (4 threads)" }
            )

            PerformanceMode.ADAPTIVE -> {
                val power = when (backend) {
                    ExecutionBackend.NPU_HEXAGON -> HexagonPowerMode.LOW_BALANCED
                    else -> HexagonPowerMode.LOW_BALANCED
                }
                ExecutionConfig(
                    backend = backend,
                    mode = mode,
                    cpuThreads = if (backend == ExecutionBackend.CPU) 4 else 2,
                    gpuLayers = if (backend == ExecutionBackend.CPU) 0 else FULL_OFFLOAD_LAYERS,
                    contextSize = effectiveContextSize.coerceIn(256, 8192),
                    flashAttention = backend != ExecutionBackend.CPU,
                    disableHexagonHmx = true, // Always off unless user explicitly tests otherwise
                    hexagonPowerMode = power,
                    hexagonOpPoll = 0,
                    useMmap = settings.useMmap,
                    promptCacheEnabled = settings.promptCacheEnabled,
                    reason = reason.ifBlank { "Adaptive selection: ${backend.displayName}" }
                )
            }
        }
    }

    /**
     * Exact environment variables consumed by llama.cpp b13630 ggml-hexagon and dynamic linker.
     */
    fun environmentFor(config: ExecutionConfig, nativeLibDir: String): Map<String, String> {
        val env = linkedMapOf<String, String>()
        if (nativeLibDir.isNotBlank()) {
            env["LD_LIBRARY_PATH"] = "$nativeLibDir:/vendor/lib64:/system/lib64"
            env["GGML_HEXAGON_LIBHTP_DIR"] = nativeLibDir
            val adspPath = "$nativeLibDir;/system/lib64;/vendor/lib64;/vendor/lib64/rfsa/adsp;/system/vendor/lib64/rfsa/adsp"
            env["ADSP_LIBRARY_PATH"] = adspPath
            env["CDSP_LIBRARY_PATH"] = adspPath
        }
        if (config.backend == ExecutionBackend.NPU_HEXAGON || config.backend == ExecutionBackend.HYBRID) {
            // Critical Hexagon correctness fix (prevents repeated numbers / corrupted output)
            env["GGML_HEXAGON_NHMX"] = if (config.disableHexagonHmx) "0" else "1"
            env["GGML_HEXAGON_POWER_MODE"] = config.hexagonPowerMode.envValue
            env["GGML_HEXAGON_OPPOLL"] = config.hexagonOpPoll.toString()
        }
        return env
    }
}
