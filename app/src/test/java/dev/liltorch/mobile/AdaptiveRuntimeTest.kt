package dev.liltorch.mobile

import dev.liltorch.mobile.domain.model.AppSettings
import dev.liltorch.mobile.domain.model.BackendValidationResult
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.HardwareProfile
import dev.liltorch.mobile.domain.model.HexagonPowerMode
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.PerformanceMode
import dev.liltorch.mobile.domain.model.TelemetrySnapshot
import dev.liltorch.mobile.domain.runtime.AdaptiveRuntime
import dev.liltorch.mobile.domain.runtime.BackendPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveRuntimeTest {

    private val runtime = AdaptiveRuntime()

    private val gt6tHardware = HardwareProfile(
        manufacturer = "realme",
        model = "RMX3853",
        device = "RE5C6C",
        androidVersion = "16",
        sdkInt = 36,
        socModel = "SM7675",
        hardwareBoard = "qcom",
        primaryAbi = "arm64-v8a",
        supportedAbis = listOf("arm64-v8a"),
        cpuCores = 8,
        cpuMaxFreqMhz = listOf(2800),
        totalRamBytes = 8L * 1024 * 1024 * 1024,
        availableRamBytes = 4L * 1024 * 1024 * 1024,
        totalStorageBytes = 256L * 1024 * 1024 * 1024,
        availableStorageBytes = 120L * 1024 * 1024 * 1024,
        gpuRendererLabel = "Adreno (TM) 732",
        openClLibraryPresent = true,
        cdsprpcLibraryPresent = true,
        adsprpcNodePresent = true,
        packagedServerPresent = true,
        hexagonHtpLibPresent = true,
        isPrimaryTargetDevice = true,
        nativeDirPath = "/data/app/lib/arm64"
    )

    private val qwen3b = ModelRecord(
        id = "m1",
        displayName = "Qwen2.5-3B-Instruct",
        fileName = "Qwen2.5-3B-Instruct-Q4_0.gguf",
        localPath = "/files/models/qwen.gguf",
        sizeBytes = 1_997_000_000L, // ~1.86 GiB
        importedAtMs = 1L
    )

    @Test
    fun adaptiveSelectsNpuOverHybridAndCpuOnTargetDevice() {
        val decision = runtime.selectExecutionConfig(
            settings = AppSettings(performanceMode = PerformanceMode.ADAPTIVE),
            hardware = gt6tHardware,
            telemetry = TelemetrySnapshot(availableRamBytes = 4L * 1024 * 1024 * 1024, batteryTempC = 34f, batteryPercent = 80),
            model = qwen3b,
            validationResults = emptyMap()
        )
        assertEquals(ExecutionBackend.NPU_HEXAGON, decision.config.backend)
        assertTrue(decision.fallbackChain.indexOf(ExecutionBackend.GPU_OPENCL) < decision.fallbackChain.indexOf(ExecutionBackend.HYBRID))
    }

    @Test
    fun adaptiveFallsBackToGpuWhenNpuFailsCorrectness() {
        val failedNpu = BackendValidationResult(
            backend = ExecutionBackend.NPU_HEXAGON,
            attempted = true,
            initialized = true,
            correctnessPassed = false,
            passedCount = 1,
            totalCount = 5,
            corruptionDetected = true,
            details = "Repeated digits"
        )
        val decision = runtime.selectExecutionConfig(
            settings = AppSettings(performanceMode = PerformanceMode.ADAPTIVE),
            hardware = gt6tHardware,
            telemetry = TelemetrySnapshot(availableRamBytes = 4L * 1024 * 1024 * 1024, batteryTempC = 34f, batteryPercent = 80),
            model = qwen3b,
            validationResults = mapOf(ExecutionBackend.NPU_HEXAGON to failedNpu)
        )
        assertEquals(ExecutionBackend.GPU_OPENCL, decision.config.backend)
    }

    @Test
    fun neverSwitchesBackendDuringActiveGeneration() {
        val activeCfg = BackendPolicy.configFor(ExecutionBackend.CPU, PerformanceMode.COMPATIBILITY, AppSettings())
        val decision = runtime.selectExecutionConfig(
            settings = AppSettings(performanceMode = PerformanceMode.PERFORMANCE),
            hardware = gt6tHardware,
            telemetry = TelemetrySnapshot(availableRamBytes = 4L * 1024 * 1024 * 1024),
            model = qwen3b,
            validationResults = emptyMap(),
            isGeneratingNow = true,
            currentActiveConfig = activeCfg
        )
        assertEquals(ExecutionBackend.CPU, decision.config.backend)
    }

    @Test
    fun thermalPressureDownshiftsPowerMode() {
        val decision = runtime.selectExecutionConfig(
            settings = AppSettings(performanceMode = PerformanceMode.PERFORMANCE),
            hardware = gt6tHardware,
            telemetry = TelemetrySnapshot(
                availableRamBytes = 4L * 1024 * 1024 * 1024,
                batteryTempC = 39.5f,
                batteryPercent = 70,
                thermalStatusCode = 2
            ),
            model = qwen3b,
            validationResults = emptyMap()
        )
        assertEquals(HexagonPowerMode.LOW_BALANCED, decision.config.hexagonPowerMode)
    }

    @Test
    fun rejectsOversizedModelWhenInsufficientRam() {
        val hugeModel = qwen3b.copy(sizeBytes = 6L * 1024 * 1024 * 1024)
        val check = runtime.checkMemoryForModel(
            model = hugeModel,
            availableRamBytes = 2L * 1024 * 1024 * 1024,
            contextSize = 1024,
            useMmap = true
        )
        assertFalse(check.canLoad)
    }
}
