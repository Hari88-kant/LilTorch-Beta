package dev.liltorch.mobile

import dev.liltorch.mobile.domain.model.AppSettings
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.HexagonPowerMode
import dev.liltorch.mobile.domain.model.PerformanceMode
import dev.liltorch.mobile.domain.runtime.BackendPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendPolicyTest {

    @Test
    fun efficiencyModeMatchesValidatedHexagonConfig() {
        val cfg = BackendPolicy.configFor(
            backend = ExecutionBackend.NPU_HEXAGON,
            mode = PerformanceMode.EFFICIENCY,
            settings = AppSettings()
        )
        assertEquals(2, cfg.cpuThreads)
        assertEquals(99, cfg.gpuLayers)
        assertEquals(0, cfg.hexagonOpPoll)
        assertTrue(cfg.flashAttention)
        assertTrue(cfg.disableHexagonHmx)
        assertEquals(HexagonPowerMode.LOW_BALANCED, cfg.hexagonPowerMode)

        val env = BackendPolicy.environmentFor(cfg, "/data/app/lib/arm64")
        assertEquals("0", env["GGML_HEXAGON_NHMX"])
        assertEquals("low_balanced", env["GGML_HEXAGON_POWER_MODE"])
        assertEquals("0", env["GGML_HEXAGON_OPPOLL"])
        assertEquals("/data/app/lib/arm64", env["GGML_HEXAGON_LIBHTP_DIR"])
    }

    @Test
    fun performanceModeUsesBalancedNotBurst() {
        val cfg = BackendPolicy.configFor(
            backend = ExecutionBackend.NPU_HEXAGON,
            mode = PerformanceMode.PERFORMANCE,
            settings = AppSettings()
        )
        assertEquals(HexagonPowerMode.BALANCED, cfg.hexagonPowerMode)
        assertTrue(cfg.disableHexagonHmx)
        assertTrue(cfg.flashAttention)
    }

    @Test
    fun batterySaverClampsContextTo512() {
        val cfg = BackendPolicy.configFor(
            backend = ExecutionBackend.NPU_HEXAGON,
            mode = PerformanceMode.BATTERY_SAVER,
            settings = AppSettings(contextLength = 2048)
        )
        assertEquals(512, cfg.contextSize)
        assertEquals(HexagonPowerMode.POWER_SAVER, cfg.hexagonPowerMode)
    }

    @Test
    fun compatibilityModeUsesValidatedCpuFourThreads() {
        val cfg = BackendPolicy.configFor(
            backend = ExecutionBackend.NPU_HEXAGON,
            mode = PerformanceMode.COMPATIBILITY,
            settings = AppSettings()
        )
        assertEquals(ExecutionBackend.CPU, cfg.backend)
        assertEquals(4, cfg.cpuThreads)
        assertEquals(0, cfg.gpuLayers)
        assertFalse(cfg.flashAttention)
    }
}
