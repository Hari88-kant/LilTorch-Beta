package dev.liltorch.mobile

import dev.liltorch.mobile.domain.model.AppSettings
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.PerformanceMode
import dev.liltorch.mobile.domain.runtime.BackendPolicy
import dev.liltorch.mobile.engine.ServerLaunchConfigBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerLaunchConfigBuilderTest {

    @Test
    fun buildsSecureLoopbackCommandAndHexagonEnv() {
        val cfg = BackendPolicy.configFor(
            backend = ExecutionBackend.NPU_HEXAGON,
            mode = PerformanceMode.EFFICIENCY,
            settings = AppSettings()
        )
        val spec = ServerLaunchConfigBuilder.build(
            binaryPath = "/data/app/lib/arm64/libllama_server.so",
            nativeLibDir = "/data/app/lib/arm64",
            modelPath = "/files/models/qwen.gguf",
            port = 43210,
            apiKey = "0123456789abcdef0123456789abcdef",
            config = cfg
        )
        assertEquals("127.0.0.1", spec.host)
        assertTrue(spec.command.contains("--offline"))
        assertTrue(spec.command.contains("--no-webui"))
        assertTrue(spec.command.contains("--api-key"))
        assertTrue(spec.command.contains("HTP0"))
        assertTrue(spec.command.contains("mmap"))
        assertEquals("0", spec.environment["GGML_HEXAGON_NHMX"])
        assertEquals("low_balanced", spec.environment["GGML_HEXAGON_POWER_MODE"])
        assertEquals("0", spec.environment["GGML_HEXAGON_OPPOLL"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsShortApiKey() {
        val cfg = BackendPolicy.configFor(ExecutionBackend.CPU, PerformanceMode.COMPATIBILITY, AppSettings())
        ServerLaunchConfigBuilder.build(
            binaryPath = "/bin/server",
            nativeLibDir = "/lib",
            modelPath = "/m.gguf",
            port = 43210,
            apiKey = "short",
            config = cfg
        )
    }
}
