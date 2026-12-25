package dev.liltorch.mobile.domain.runtime

import dev.liltorch.mobile.domain.model.BenchmarkRun
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.PerformanceMode

/**
 * Reference hardware measurements obtained on the physical target device (Realme GT 6T, RMX3853,
 * Snapdragon 7+ Gen 3 / SM7675, Adreno 732, Hexagon v73, 8 GB RAM, Android 16) via Termux with
 * Qwen2.5-3B-Instruct-Q4_0.gguf and llama.cpp b13630.
 *
 * IMPORTANT: These are REFERENCE Termux results — NOT guaranteed APK performance, battery
 * efficiency, or sustained application throughput. Every item has `isReferenceTermux = true` so
 * the UI always separates reference baselines from actual on-device APK measurements.
 */
object ReferenceBenchmarks {
    const val MODEL_NAME = "Qwen2.5-3B-Instruct-Q4_0.gguf"
    const val MODEL_SHA256 = "670d82d0fbee6289b661eb323612c65bd2e97ec8c65cdbd9131aa44d30e9816a"
    const val LLAMA_CPP_TAG = "b13630"
    const val LLAMA_CPP_COMMIT = "feee865ca"
    const val SNAPDRAGON_ARCHIVE_URL =
        "https://github.com/ggml-org/llama.cpp/releases/download/b13630/llama-b13630-bin-android-arm64-snapdragon.tar.gz"
    const val SNAPDRAGON_ARCHIVE_SHA256 =
        "10a4774be4c4f0ce288cb127d95d3af0057f02f993aa28e3d1ba2b7acec857b8"

    val termuxRuns: List<BenchmarkRun> = listOf(
        BenchmarkRun(
            id = "ref-cpu-2t",
            modelName = MODEL_NAME,
            backend = ExecutionBackend.CPU,
            performanceMode = PerformanceMode.COMPATIBILITY,
            cpuThreads = 2,
            gpuLayers = 0,
            contextSize = 1024,
            flashAttention = false,
            hexagonHmxDisabled = true,
            hexagonPowerMode = "n/a",
            hexagonOpPoll = 0,
            tokensPerSecond = 8.71,
            promptTokensPerSecond = 0.0,
            timeToFirstTokenMs = 0.0,
            generatedTokens = 128,
            startBatteryTempC = null,
            maxBatteryTempC = null,
            batteryPercentStart = null,
            batteryPercentEnd = null,
            correctnessPassed = true,
            isReferenceTermux = true,
            notes = "Termux reference: CPU 2 threads",
            timestampMs = 0L
        ),
        BenchmarkRun(
            id = "ref-cpu-4t",
            modelName = MODEL_NAME,
            backend = ExecutionBackend.CPU,
            performanceMode = PerformanceMode.COMPATIBILITY,
            cpuThreads = 4,
            gpuLayers = 0,
            contextSize = 1024,
            flashAttention = false,
            hexagonHmxDisabled = true,
            hexagonPowerMode = "n/a",
            hexagonOpPoll = 0,
            tokensPerSecond = 9.27,
            promptTokensPerSecond = 0.0,
            timeToFirstTokenMs = 0.0,
            generatedTokens = 128,
            startBatteryTempC = null,
            maxBatteryTempC = null,
            batteryPercentStart = null,
            batteryPercentEnd = null,
            correctnessPassed = true,
            isReferenceTermux = true,
            notes = "Termux reference: CPU 4 threads (6t=5.53, 8t=6.39)",
            timestampMs = 0L
        ),
        BenchmarkRun(
            id = "ref-gpu-ocl-full",
            modelName = MODEL_NAME,
            backend = ExecutionBackend.GPU_OPENCL,
            performanceMode = PerformanceMode.ADAPTIVE,
            cpuThreads = 2,
            gpuLayers = 99,
            contextSize = 1024,
            flashAttention = true,
            hexagonHmxDisabled = true,
            hexagonPowerMode = "n/a",
            hexagonOpPoll = 0,
            tokensPerSecond = 13.33,
            promptTokensPerSecond = 0.0,
            timeToFirstTokenMs = 0.0,
            generatedTokens = 128,
            startBatteryTempC = null,
            maxBatteryTempC = null,
            batteryPercentStart = null,
            batteryPercentEnd = null,
            correctnessPassed = true,
            isReferenceTermux = true,
            notes = "Termux reference: OpenCL full offload (8L=6.89, 24L=10.07)",
            timestampMs = 0L
        ),
        BenchmarkRun(
            id = "ref-hybrid",
            modelName = MODEL_NAME,
            backend = ExecutionBackend.HYBRID,
            performanceMode = PerformanceMode.ADAPTIVE,
            cpuThreads = 2,
            gpuLayers = 99,
            contextSize = 1024,
            flashAttention = true,
            hexagonHmxDisabled = true,
            hexagonPowerMode = "balanced",
            hexagonOpPoll = 0,
            tokensPerSecond = 10.67,
            promptTokensPerSecond = 0.0,
            timeToFirstTokenMs = 0.0,
            generatedTokens = 128,
            startBatteryTempC = null,
            maxBatteryTempC = null,
            batteryPercentStart = null,
            batteryPercentEnd = null,
            correctnessPassed = true,
            isReferenceTermux = true,
            notes = "Termux reference: Hybrid NPU/GPU experiment (slower than NPU-only)",
            timestampMs = 0L
        ),
        BenchmarkRun(
            id = "ref-npu-power-saver",
            modelName = MODEL_NAME,
            backend = ExecutionBackend.NPU_HEXAGON,
            performanceMode = PerformanceMode.BATTERY_SAVER,
            cpuThreads = 2,
            gpuLayers = 99,
            contextSize = 1024,
            flashAttention = true,
            hexagonHmxDisabled = true,
            hexagonPowerMode = "power_saver",
            hexagonOpPoll = 0,
            tokensPerSecond = 16.47,
            promptTokensPerSecond = 0.0,
            timeToFirstTokenMs = 0.0,
            generatedTokens = 128,
            startBatteryTempC = null,
            maxBatteryTempC = null,
            batteryPercentStart = null,
            batteryPercentEnd = null,
            correctnessPassed = true,
            isReferenceTermux = true,
            notes = "Termux reference: HTP0 power_saver, NHMX=0, FA on",
            timestampMs = 0L
        ),
        BenchmarkRun(
            id = "ref-npu-low-balanced-thermal",
            modelName = MODEL_NAME,
            backend = ExecutionBackend.NPU_HEXAGON,
            performanceMode = PerformanceMode.EFFICIENCY,
            cpuThreads = 2,
            gpuLayers = 99,
            contextSize = 1024,
            flashAttention = true,
            hexagonHmxDisabled = true,
            hexagonPowerMode = "low_balanced",
            hexagonOpPoll = 0,
            tokensPerSecond = 20.77,
            promptTokensPerSecond = 0.0,
            timeToFirstTokenMs = 0.0,
            generatedTokens = 256,
            startBatteryTempC = 37.5f,
            maxBatteryTempC = 37.5f,
            batteryPercentStart = null,
            batteryPercentEnd = null,
            correctnessPassed = true,
            isReferenceTermux = true,
            notes = "Termux thermally monitored (synthetic peak 22.04 t/s)",
            timestampMs = 0L
        ),
        BenchmarkRun(
            id = "ref-npu-balanced-thermal",
            modelName = MODEL_NAME,
            backend = ExecutionBackend.NPU_HEXAGON,
            performanceMode = PerformanceMode.PERFORMANCE,
            cpuThreads = 2,
            gpuLayers = 99,
            contextSize = 1024,
            flashAttention = true,
            hexagonHmxDisabled = true,
            hexagonPowerMode = "balanced",
            hexagonOpPoll = 0,
            tokensPerSecond = 23.82,
            promptTokensPerSecond = 0.0,
            timeToFirstTokenMs = 0.0,
            generatedTokens = 256,
            startBatteryTempC = 37.5f,
            maxBatteryTempC = 38.0f,
            batteryPercentStart = null,
            batteryPercentEnd = null,
            correctnessPassed = true,
            isReferenceTermux = true,
            notes = "Termux thermally monitored (poll=0 peak 24.67 t/s, 60x256 sustained avg 21.84 t/s)",
            timestampMs = 0L
        )
    )
}
