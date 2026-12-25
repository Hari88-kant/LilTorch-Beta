package dev.liltorch.mobile.domain.runtime

import dev.liltorch.mobile.domain.model.AppSettings
import dev.liltorch.mobile.domain.model.BackendValidationResult
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.model.HardwareProfile
import dev.liltorch.mobile.domain.model.HexagonPowerMode
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.PerformanceMode
import dev.liltorch.mobile.domain.model.TelemetrySnapshot

/**
 * LilTorch Adaptive Runtime: selects the best validated backend and execution configuration
 * at safe request boundaries based on actual validation results, historical throughput, RAM,
 * battery level, and Android thermal state.
 *
 * Design principles:
 * - Never assumes hybrid execution is faster (benchmark showed 10.67 t/s vs 24.67 t/s NPU-only).
 * - Never switches backends mid-generation.
 * - Rejects oversized model loads when free memory is insufficient.
 */
class AdaptiveRuntime {

    data class LoadMemoryCheck(
        val canLoad: Boolean,
        val requiredBytes: Long,
        val availableBytes: Long,
        val warning: String? = null
    )

    data class SelectionDecision(
        val config: ExecutionConfig,
        val fallbackChain: List<ExecutionBackend>,
        val rationale: String
    )

    /**
     * Prevents simultaneous oversized model loads when free RAM cannot hold weights + KV cache.
     */
    fun checkMemoryForModel(
        model: ModelRecord,
        availableRamBytes: Long,
        contextSize: Int,
        useMmap: Boolean
    ): LoadMemoryCheck {
        // Memory-mapped loading reduces immediate anonymous heap spike, but working pages + KV
        // cache still require substantial physical RAM to avoid severe thrashing/OOM kills.
        val kvBytes = estimateKvCacheBytes(contextSize)
        val weightWorkingFactor = if (useMmap) 0.90 else 1.25
        val overheadBytes = 320L * 1024L * 1024L // Runtime + buffers + Android UI margin
        val requiredBytes = (model.sizeBytes * weightWorkingFactor).toLong() + kvBytes + overheadBytes

        return when {
            availableRamBytes <= 0L -> LoadMemoryCheck(
                canLoad = true,
                requiredBytes = requiredBytes,
                availableBytes = availableRamBytes,
                warning = "Available RAM telemetry unavailable; proceed cautiously."
            )
            availableRamBytes < (model.sizeBytes * 0.70).toLong() -> LoadMemoryCheck(
                canLoad = false,
                requiredBytes = requiredBytes,
                availableBytes = availableRamBytes,
                warning = "Insufficient free RAM (${formatGiB(availableRamBytes)} free, need ~${formatGiB(requiredBytes)}). Close background apps or pick a smaller quantized model."
            )
            availableRamBytes < requiredBytes -> LoadMemoryCheck(
                canLoad = true,
                requiredBytes = requiredBytes,
                availableBytes = availableRamBytes,
                warning = "Tight memory (${formatGiB(availableRamBytes)} free vs ~${formatGiB(requiredBytes)} recommended). Context clamped conservatively."
            )
            else -> LoadMemoryCheck(
                canLoad = true,
                requiredBytes = requiredBytes,
                availableBytes = availableRamBytes
            )
        }
    }

    /**
     * Conservative KV cache estimate for ~3B class transformer with f16 KV.
     */
    fun estimateKvCacheBytes(contextSize: Int): Long {
        val bytesPerToken = 160L * 1024L // ~160 KiB/tok rough upper bound for Qwen2.5-3B f16 KV
        return contextSize.coerceAtLeast(256) * bytesPerToken
    }

    fun selectExecutionConfig(
        settings: AppSettings,
        hardware: HardwareProfile?,
        telemetry: TelemetrySnapshot,
        model: ModelRecord?,
        validationResults: Map<ExecutionBackend, BackendValidationResult>,
        measuredTpsByBackend: Map<ExecutionBackend, Double> = emptyMap(),
        isGeneratingNow: Boolean = false,
        currentActiveConfig: ExecutionConfig? = null
    ): SelectionDecision {
        // Strict boundary safety: do NOT switch backends during active token generation.
        if (isGeneratingNow && currentActiveConfig != null) {
            return SelectionDecision(
                config = currentActiveConfig,
                fallbackChain = listOf(currentActiveConfig.backend),
                rationale = "Keeping active backend ${currentActiveConfig.backend.shortLabel} until generation boundary."
            )
        }

        val thermalElevated = isThermalElevated(telemetry, settings)
        val batteryLow = (telemetry.batteryPercent ?: 100) <= settings.thermalPolicy.reduceWorkloadBelowPercent &&
            !telemetry.isCharging

        val effectiveCtx = ContextBudgetManager.recommendContextSize(
            requestedContext = settings.contextLength,
            availableRamBytes = telemetry.availableRamBytes.takeIf { it > 0 } ?: (hardware?.availableRamBytes ?: 0L),
            modelSizeBytes = model?.sizeBytes ?: (1_997_000_000L),
            isBatterySaverOrLowBattery = settings.performanceMode == PerformanceMode.BATTERY_SAVER || batteryLow
        )

        val candidates = availableCandidates(hardware, validationResults)
        val fallbackChain = buildFallbackChain(candidates, validationResults, measuredTpsByBackend)

        val chosenBackend = when (settings.performanceMode) {
            PerformanceMode.COMPATIBILITY -> ExecutionBackend.CPU
            PerformanceMode.EFFICIENCY,
            PerformanceMode.PERFORMANCE -> {
                if (ExecutionBackend.NPU_HEXAGON in candidates && isNotFailed(ExecutionBackend.NPU_HEXAGON, validationResults)) {
                    ExecutionBackend.NPU_HEXAGON
                } else {
                    fallbackChain.firstOrNull() ?: ExecutionBackend.CPU
                }
            }
            PerformanceMode.BATTERY_SAVER -> {
                when {
                    ExecutionBackend.NPU_HEXAGON in candidates && isNotFailed(ExecutionBackend.NPU_HEXAGON, validationResults) ->
                        ExecutionBackend.NPU_HEXAGON
                    else -> ExecutionBackend.CPU
                }
            }
            PerformanceMode.ADAPTIVE -> {
                // Score validated backends strictly on evidence; do NOT prefer HYBRID unless measured faster.
                fallbackChain.firstOrNull() ?: ExecutionBackend.CPU
            }
        }

        var config = BackendPolicy.configFor(
            backend = chosenBackend,
            mode = settings.performanceMode,
            settings = settings,
            effectiveContextSize = effectiveCtx
        )

        val notes = mutableListOf<String>()
        notes += "Selected ${chosenBackend.displayName} (${settings.performanceMode.title})"

        if (chosenBackend == ExecutionBackend.NPU_HEXAGON && (thermalElevated || batteryLow) &&
            settings.performanceMode != PerformanceMode.BATTERY_SAVER
        ) {
            val downshiftedPower = if (batteryLow) HexagonPowerMode.POWER_SAVER else HexagonPowerMode.LOW_BALANCED
            config = config.copy(hexagonPowerMode = downshiftedPower)
            notes += "stepped power mode down to ${downshiftedPower.envValue} due to ${if (batteryLow) "low battery" else "thermal pressure"}"
        }

        if (settings.performanceMode == PerformanceMode.ADAPTIVE && measuredTpsByBackend.isNotEmpty()) {
            val measured = measuredTpsByBackend[chosenBackend]
            if (measured != null) {
                notes += "using measured app throughput %.1f tok/s".format(measured)
            }
        }

        if (effectiveCtx < settings.contextLength) {
            notes += "context budgeted to $effectiveCtx (requested ${settings.contextLength})"
        }

        val rationale = notes.joinToString("; ")
        return SelectionDecision(
            config = config.copy(reason = rationale),
            fallbackChain = fallbackChain,
            rationale = rationale
        )
    }

    fun nextFallbackBackend(
        failedBackend: ExecutionBackend,
        fallbackChain: List<ExecutionBackend>
    ): ExecutionBackend? {
        val idx = fallbackChain.indexOf(failedBackend)
        return when {
            idx >= 0 && idx + 1 < fallbackChain.size -> fallbackChain[idx + 1]
            failedBackend != ExecutionBackend.CPU -> ExecutionBackend.CPU
            else -> null
        }
    }

    private fun availableCandidates(
        hardware: HardwareProfile?,
        validations: Map<ExecutionBackend, BackendValidationResult>
    ): List<ExecutionBackend> {
        val list = mutableListOf<ExecutionBackend>()
        val vendor = dev.liltorch.mobile.domain.runtime.backends.SocVendorDetector.detect(hardware)
        val isQualcommOrUnknown = hardware == null || vendor == dev.liltorch.mobile.domain.runtime.backends.SocVendor.QUALCOMM
        val hasNpu = isQualcommOrUnknown && (hardware == null || (hardware.hexagonHtpLibPresent && hardware.cdsprpcLibraryPresent))
        val hasGpu = isQualcommOrUnknown && (hardware == null || hardware.openClLibraryPresent)

        if (hasNpu && isNotFailed(ExecutionBackend.NPU_HEXAGON, validations)) {
            list += ExecutionBackend.NPU_HEXAGON
        }
        if (hasGpu && isNotFailed(ExecutionBackend.GPU_OPENCL, validations)) {
            list += ExecutionBackend.GPU_OPENCL
        }
        if (hasNpu && hasGpu && isNotFailed(ExecutionBackend.HYBRID, validations)) {
            list += ExecutionBackend.HYBRID
        }
        list += ExecutionBackend.CPU
        return list.distinct()
    }

    private fun buildFallbackChain(
        candidates: List<ExecutionBackend>,
        validations: Map<ExecutionBackend, BackendValidationResult>,
        measuredTpsByBackend: Map<ExecutionBackend, Double>
    ): List<ExecutionBackend> {
        return candidates.sortedByDescending { backend ->
            val validation = validations[backend]
            val validatedBonus = if (validation?.correctnessPassed == true) 100.0 else 0.0
            val measuredScore = measuredTpsByBackend[backend] ?: 0.0
            // Prior evidence (Termux reference ranking): NPU (24.6) > GPU (13.3) > Hybrid (10.7) > CPU (9.3)
            // Hybrid stays below GPU/NPU unless actually measured faster on-device.
            val evidencePrior = when (backend) {
                ExecutionBackend.NPU_HEXAGON -> 24.0
                ExecutionBackend.GPU_OPENCL -> 13.0
                ExecutionBackend.HYBRID -> 10.5
                ExecutionBackend.CPU -> 9.0
            }
            validatedBonus + if (measuredScore > 0.0) measuredScore else evidencePrior
        }
    }

    private fun isNotFailed(
        backend: ExecutionBackend,
        validations: Map<ExecutionBackend, BackendValidationResult>
    ): Boolean {
        val res = validations[backend] ?: return true
        return !res.attempted || (res.initialized && res.correctnessPassed && !res.corruptionDetected)
    }

    private fun isThermalElevated(telemetry: TelemetrySnapshot, settings: AppSettings): Boolean {
        val status = telemetry.thermalStatusCode ?: 0
        val temp = telemetry.batteryTempC ?: 0f
        return status >= settings.thermalPolicy.warnThermalStatusLevel ||
            temp >= settings.thermalPolicy.maxStartBatteryTempC
    }

    private fun formatGiB(bytes: Long): String = "%.2f GiB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}
