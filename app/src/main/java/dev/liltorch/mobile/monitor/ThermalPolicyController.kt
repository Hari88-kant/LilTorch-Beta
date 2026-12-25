package dev.liltorch.mobile.monitor

import dev.liltorch.mobile.domain.model.TelemetrySnapshot
import dev.liltorch.mobile.domain.model.ThermalPolicy

enum class ThermalAction {
    PROCEED,
    WARN_REDUCE_WORKLOAD,
    PAUSE_GENERATION
}

data class ThermalDecision(
    val action: ThermalAction,
    val reason: String? = null
)

/**
 * Pure Kotlin conservative experimental thermal & battery guardrail policy.
 *
 * Reference initial guardrails from physical Realme GT 6T benchmark testing:
 * - Start benchmarks below 38°C battery temperature.
 * - Stop benchmark generation at 42°C battery temperature, a +3°C rise,
 *   moderate-or-higher Android thermal status, or battery <= 15%.
 *
 * IMPORTANT: These are experimental app-level limits, NOT guaranteed hardware safety thresholds.
 * They never bypass Android's platform thermal protections.
 */
object ThermalPolicyController {

    fun checkBenchmarkStart(
        telemetry: TelemetrySnapshot,
        policy: ThermalPolicy
    ): ThermalDecision {
        if (!policy.enabled) return ThermalDecision(ThermalAction.PROCEED)

        val temp = telemetry.batteryTempC
        if (temp != null && temp >= policy.maxStartBatteryTempC) {
            return ThermalDecision(
                ThermalAction.PAUSE_GENERATION,
                "Battery temperature %.1f°C is at or above %.1f°C start guardrail. Let device cool down first."
                    .format(temp, policy.maxStartBatteryTempC)
            )
        }

        val status = telemetry.thermalStatusCode ?: 0
        if (status >= policy.warnThermalStatusLevel) {
            return ThermalDecision(
                ThermalAction.PAUSE_GENERATION,
                "Android thermal status is ${telemetry.thermalStatusLabel}. Wait until device cools before benchmarking."
            )
        }

        val pct = telemetry.batteryPercent
        if (pct != null && pct <= policy.lowBatteryPausePercent && !telemetry.isCharging) {
            return ThermalDecision(
                ThermalAction.PAUSE_GENERATION,
                "Battery level is $pct% (at or below ${policy.lowBatteryPausePercent}% guardrail)."
            )
        }

        return ThermalDecision(ThermalAction.PROCEED)
    }

    fun evaluateActiveRun(
        telemetry: TelemetrySnapshot,
        policy: ThermalPolicy,
        baselineBatteryTempC: Float? = null,
        isBenchmark: Boolean = false
    ): ThermalDecision {
        if (!policy.enabled) return ThermalDecision(ThermalAction.PROCEED)

        val temp = telemetry.batteryTempC
        if (temp != null && temp >= policy.pauseBatteryTempC) {
            return ThermalDecision(
                ThermalAction.PAUSE_GENERATION,
                "Paused: battery temperature reached %.1f°C (limit %.1f°C)."
                    .format(temp, policy.pauseBatteryTempC)
            )
        }

        if (temp != null && baselineBatteryTempC != null && (temp - baselineBatteryTempC) >= policy.maxTempRiseC) {
            return ThermalDecision(
                ThermalAction.PAUSE_GENERATION,
                "Paused: battery temperature rose %.1f°C during run (limit +%.1f°C)."
                    .format(temp - baselineBatteryTempC, policy.maxTempRiseC)
            )
        }

        val status = telemetry.thermalStatusCode ?: 0
        val stopThermalLevel = if (isBenchmark && policy.benchmarkStopOnModerateThermal) {
            policy.warnThermalStatusLevel
        } else {
            policy.pauseThermalStatusLevel
        }
        if (status >= stopThermalLevel) {
            return ThermalDecision(
                ThermalAction.PAUSE_GENERATION,
                "Paused: Android thermal status is ${telemetry.thermalStatusLabel}."
            )
        }

        val pct = telemetry.batteryPercent
        if (pct != null && pct <= policy.lowBatteryPausePercent && !telemetry.isCharging) {
            return ThermalDecision(
                ThermalAction.PAUSE_GENERATION,
                "Paused: battery reached $pct% (limit ${policy.lowBatteryPausePercent}%)."
            )
        }

        // Non-fatal warning / workload reduction conditions
        if (status >= policy.warnThermalStatusLevel) {
            return ThermalDecision(
                ThermalAction.WARN_REDUCE_WORKLOAD,
                "Thermal pressure elevated (${telemetry.thermalStatusLabel}). Reducing workload."
            )
        }
        if (temp != null && temp >= policy.maxStartBatteryTempC) {
            return ThermalDecision(
                ThermalAction.WARN_REDUCE_WORKLOAD,
                "Battery warm (%.1f°C). Switching to conservative power profile at next turn."
                    .format(temp)
            )
        }
        if (pct != null && pct <= policy.reduceWorkloadBelowPercent && !telemetry.isCharging) {
            return ThermalDecision(
                ThermalAction.WARN_REDUCE_WORKLOAD,
                "Battery low ($pct%). Reducing context and power profile."
            )
        }

        return ThermalDecision(ThermalAction.PROCEED)
    }

    fun thermalStatusLabel(code: Int?): String = when (code) {
        0 -> "None"
        1 -> "Light"
        2 -> "Moderate"
        3 -> "Severe"
        4 -> "Critical"
        5 -> "Emergency"
        6 -> "Shutdown"
        else -> "Unavailable"
    }
}
