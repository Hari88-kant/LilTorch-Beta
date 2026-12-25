package dev.liltorch.mobile.engine

import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.runtime.BackendPolicy

/**
 * Pure Kotlin launch configuration builder verified against llama.cpp b13630 tools/server/README.md.
 * Always binds loopback-only (127.0.0.1), disables webui, runs offline, and requires an API key.
 */
data class ServerLaunchSpec(
    val command: List<String>,
    val environment: Map<String, String>,
    val host: String,
    val port: Int,
    val apiKey: String
)

object ServerLaunchConfigBuilder {

    const val LOOPBACK_HOST = "127.0.0.1"
    const val SERVER_BINARY_NAME = "libllama_server.so"

    fun build(
        binaryPath: String,
        nativeLibDir: String,
        modelPath: String,
        port: Int,
        apiKey: String,
        config: ExecutionConfig
    ): ServerLaunchSpec {
        require(port in 1024..65535) { "Port must be an unprivileged TCP port: $port" }
        require(apiKey.length >= 16) { "Loopback API key must be at least 16 characters." }

        val args = mutableListOf(
            binaryPath,
            "--model", modelPath,
            "--host", LOOPBACK_HOST,
            "--port", port.toString(),
            "--api-key", apiKey,
            "--offline",
            "--no-webui",
            "--parallel", "1",
            "--fit", "off",
            "--ctx-size", config.contextSize.toString(),
            "--batch-size", config.batchSize.toString(),
            "--threads", config.cpuThreads.toString(),
            "--threads-batch", config.cpuThreads.toString(),
            "--device", config.backend.llamaDeviceArg,
            "--n-gpu-layers", config.gpuLayers.toString(),
            "--flash-attn", if (config.flashAttention) "on" else "off",
            "--load-mode", if (config.useMmap) "mmap" else "none",
            "--cache-type-k", config.kvCacheTypeK,
            "--cache-type-v", config.kvCacheTypeV,
            if (config.promptCacheEnabled) "--cache-prompt" else "--no-cache-prompt"
        )

        val env = BackendPolicy.environmentFor(config, nativeLibDir)
        return ServerLaunchSpec(
            command = args,
            environment = env,
            host = LOOPBACK_HOST,
            port = port,
            apiKey = apiKey
        )
    }
}
