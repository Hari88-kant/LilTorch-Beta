package dev.liltorch.mobile

import dev.liltorch.mobile.domain.model.TelemetrySnapshot
import dev.liltorch.mobile.domain.model.ThermalPolicy
import dev.liltorch.mobile.monitor.ThermalAction
import dev.liltorch.mobile.monitor.ThermalPolicyController
import org.junit.Assert.assertEquals
import org.junit.Test

class ThermalPolicyControllerTest {

    private val policy = ThermalPolicy()

    @Test
    fun blocksBenchmarkStartAt38COrAbove() {
        val hot = TelemetrySnapshot(batteryTempC = 38.0f, batteryPercent = 80, thermalStatusCode = 0)
        assertEquals(ThermalAction.PAUSE_GENERATION, ThermalPolicyController.checkBenchmarkStart(hot, policy).action)
    }

    @Test
    fun allowsBenchmarkStartBelow38C() {
        val cool = TelemetrySnapshot(batteryTempC = 35.5f, batteryPercent = 80, thermalStatusCode = 0)
        assertEquals(ThermalAction.PROCEED, ThermalPolicyController.checkBenchmarkStart(cool, policy).action)
    }

    @Test
    fun pausesActiveRunAt42C() {
        val snap = TelemetrySnapshot(batteryTempC = 42.0f, batteryPercent = 70, thermalStatusCode = 1)
        assertEquals(ThermalAction.PAUSE_GENERATION, ThermalPolicyController.evaluateActiveRun(snap, policy, 40.0f).action)
    }

    @Test
    fun pausesActiveRunOn3CRise() {
        val snap = TelemetrySnapshot(batteryTempC = 39.5f, batteryPercent = 70, thermalStatusCode = 0)
        assertEquals(ThermalAction.PAUSE_GENERATION, ThermalPolicyController.evaluateActiveRun(snap, policy, 36.5f).action)
    }

    @Test
    fun pausesBenchmarkOnModerateThermalStatus() {
        val snap = TelemetrySnapshot(batteryTempC = 37.0f, batteryPercent = 70, thermalStatusCode = 2, thermalStatusLabel = "Moderate")
        assertEquals(
            ThermalAction.PAUSE_GENERATION,
            ThermalPolicyController.evaluateActiveRun(snap, policy, 36.0f, isBenchmark = true).action
        )
    }

    @Test
    fun pausesAtLowBatteryWhenNotChargingButAllowsWhenCharging() {
        val discharging = TelemetrySnapshot(batteryTempC = 34.0f, batteryPercent = 15, isCharging = false)
        val charging = TelemetrySnapshot(batteryTempC = 34.0f, batteryPercent = 15, isCharging = true)
        assertEquals(ThermalAction.PAUSE_GENERATION, ThermalPolicyController.evaluateActiveRun(discharging, policy).action)
        assertEquals(ThermalAction.PROCEED, ThermalPolicyController.evaluateActiveRun(charging, policy).action)
    }
}
