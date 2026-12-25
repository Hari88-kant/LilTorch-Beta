package dev.liltorch.mobile.monitor

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import dev.liltorch.mobile.domain.model.TelemetrySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Monitors real Android memory, battery temperature, battery level, charging state, and
 * PowerManager thermal status. Explicitly distinguishes battery temperature from CPU/NPU
 * sensors and NEVER fabricates unavailable readings (`cpuTempC`/`npuTempC` stay null unless
 * legitimately readable without root).
 */
class ThermalBatteryMonitor(private val context: Context) {

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    private val _snapshot = MutableStateFlow(sampleNow())
    val snapshot: StateFlow<TelemetrySnapshot> = _snapshot.asStateFlow()

    private var thermalListenerRegistered = false

    fun startThermalListener() {
        if (thermalListenerRegistered) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                powerManager.addThermalStatusListener { status ->
                    _snapshot.update { prev ->
                        prev.copy(
                            timestampMs = System.currentTimeMillis(),
                            thermalStatusCode = status,
                            thermalStatusLabel = ThermalPolicyController.thermalStatusLabel(status)
                        )
                    }
                }
                thermalListenerRegistered = true
            }
        }
    }

    fun refresh(
        updater: (TelemetrySnapshot) -> TelemetrySnapshot = { it }
    ): TelemetrySnapshot {
        val current = sampleNow()
        val prev = _snapshot.value
        val merged = updater(
            current.copy(
                activeBackend = prev.activeBackend,
                activePowerMode = prev.activePowerMode,
                isModelLoaded = prev.isModelLoaded,
                loadedModelName = prev.loadedModelName,
                contextUsedTokens = prev.contextUsedTokens,
                contextLimitTokens = prev.contextLimitTokens,
                lastTps = prev.lastTps,
                lastPromptTps = prev.lastPromptTps,
                lastTtftMs = prev.lastTtftMs,
                thermalWarningMessage = prev.thermalWarningMessage
            )
        )
        _snapshot.value = merged
        return merged
    }

    fun updateRuntimeState(transform: (TelemetrySnapshot) -> TelemetrySnapshot) {
        _snapshot.update(transform)
    }

    private fun sampleNow(): TelemetrySnapshot {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val appPssBytes = Debug.getPss() * 1024L

        val batteryIntent: Intent? = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val batteryTempC = if (tempTenths != null && tempTenths != Int.MIN_VALUE) {
            tempTenths / 10.0f
        } else null

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt() else null

        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val thermalCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { powerManager.currentThermalStatus }.getOrNull()
        } else null

        return TelemetrySnapshot(
            timestampMs = System.currentTimeMillis(),
            availableRamBytes = memInfo.availMem,
            totalRamBytes = memInfo.totalMem,
            appUsedRamBytes = appPssBytes,
            batteryTempC = batteryTempC,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            thermalStatusCode = thermalCode,
            thermalStatusLabel = ThermalPolicyController.thermalStatusLabel(thermalCode),
            cpuTempC = null, // Not exposed reliably without root on Android 16; never fabricated
            npuTempC = null  // Not exposed reliably without root on Android 16; never fabricated
        )
    }
}
