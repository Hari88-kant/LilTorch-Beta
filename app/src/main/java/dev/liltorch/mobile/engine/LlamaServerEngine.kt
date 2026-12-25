package dev.liltorch.mobile.engine

import android.content.Context
import android.util.Log
import dev.liltorch.mobile.data.security.KeystoreSecretBox
import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.model.GenerationMetrics
import dev.liltorch.mobile.domain.model.MessageRole
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.SamplingSettings
import dev.liltorch.mobile.domain.runtime.BackendPolicy
import dev.liltorch.mobile.domain.runtime.EngineLoadState
import dev.liltorch.mobile.domain.runtime.EngineStreamEvent
import dev.liltorch.mobile.domain.runtime.InferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Production engine backed by the verified llama.cpp b13630 Snapdragon `llama-server` executable,
 * packaged as `jniLibs/arm64-v8a/libllama_server.so` with `useLegacyPackaging = true` so it is
 * extracted to executable `applicationInfo.nativeLibraryDir` (Android 10-16 W^X compliant, no root).
 *
 * Security invariants:
 * - Binds strictly to 127.0.0.1 on an ephemeral port.
 * - Authenticates every request with a fresh CSPRNG per-session API key (`Authorization: Bearer`).
 * - Passes `--offline` and `--no-webui`.
 * - Shuts down cleanly on unload or app backgrounding.
 */
class LlamaServerEngine(
    private val context: Context
) : InferenceEngine {

    override val engineName: String = "llama-server (b13630 loopback)"

    private val lifecycleMutex = Mutex()
    private val cancelRequested = AtomicBoolean(false)
    private val activeConnection = AtomicReference<HttpURLConnection?>(null)
    private val stateRef = AtomicReference(EngineLoadState(engineKind = engineName))

    @Volatile private var process: Process? = null
    @Volatile private var currentPort: Int = -1
    @Volatile private var currentApiKey: String = ""
    private val recentLogs = ArrayDeque<String>()

    private val nativeLibDir: String get() = context.applicationInfo.nativeLibraryDir ?: ""
    private val serverBinary: File get() = File(nativeLibDir, ServerLaunchConfigBuilder.SERVER_BINARY_NAME)

    override fun isBinaryAvailable(): Boolean = serverBinary.exists() && serverBinary.canExecute()

    override suspend fun listAvailableDevices(): List<String> = withContext(Dispatchers.IO) {
        if (!isBinaryAvailable()) return@withContext emptyList()
        runCatching {
            val pb = ProcessBuilder(serverBinary.absolutePath, "--list-devices")
            val env = pb.environment()
            env["LD_LIBRARY_PATH"] = "$nativeLibDir:/vendor/lib64:/system/lib64"
            env["GGML_HEXAGON_LIBHTP_DIR"] = nativeLibDir
            val adsp = "$nativeLibDir;/system/lib64;/vendor/lib64;/vendor/lib64/rfsa/adsp;/system/vendor/lib64/rfsa/adsp"
            env["ADSP_LIBRARY_PATH"] = adsp
            env["CDSP_LIBRARY_PATH"] = adsp
            env["GGML_HEXAGON_NHMX"] = "0"
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor()
            parseDeviceNames(output)
        }.getOrElse {
            Log.w(TAG, "Failed to list llama-server devices", it)
            emptyList()
        }
    }

    override suspend fun loadModel(
        model: ModelRecord,
        config: ExecutionConfig,
        onProgress: (Float, String) -> Unit
    ): Result<EngineLoadState> = lifecycleMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                stopProcessLocked()
                recentLogs.clear()

                if (!isBinaryAvailable()) {
                    throw IllegalStateException(
                        "Native binary ${ServerLaunchConfigBuilder.SERVER_BINARY_NAME} not found in $nativeLibDir. " +
                            "Stage llama.cpp b13630 ARM64 Snapdragon binaries using scripts/fetch_llama_cpp.sh and rebuild."
                    )
                }

                val modelFile = File(model.localPath)
                if (!modelFile.exists() || !modelFile.canRead()) {
                    throw IllegalStateException("Model file not readable at ${model.localPath}")
                }

                onProgress(0.10f, "Allocating authenticated loopback endpoint...")
                val port = pickFreeLoopbackPort()
                val apiKey = KeystoreSecretBox.generateSessionToken()
                val spec = ServerLaunchConfigBuilder.build(
                    binaryPath = serverBinary.absolutePath,
                    nativeLibDir = nativeLibDir,
                    modelPath = modelFile.absolutePath,
                    port = port,
                    apiKey = apiKey,
                    config = config
                )

                onProgress(0.25f, "Starting llama-server (${config.backend.shortLabel})...")
                val pb = ProcessBuilder(spec.command)
                pb.redirectErrorStream(true)
                val env = pb.environment()
                spec.environment.forEach { (k, v) -> env[k] = v }

                val proc = pb.start()
                process = proc
                currentPort = port
                currentApiKey = apiKey

                // Drain stdout/stderr asynchronously to prevent pipe deadlocks
                val logThread = Thread({
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                            lines.forEach { line ->
                                synchronized(recentLogs) {
                                    if (recentLogs.size >= 80) recentLogs.removeFirst()
                                    recentLogs.addLast(line)
                                }
                                Log.d(TAG, "[llama] $line")
                            }
                        }
                    }
                }, "liltorch-llama-logs")
                logThread.isDaemon = true
                logThread.start()

                onProgress(0.45f, "Loading GGUF weights and initializing backend...")
                val deadlineMs = System.currentTimeMillis() + LOAD_TIMEOUT_MS
                var ready = false
                while (System.currentTimeMillis() < deadlineMs) {
                    if (!proc.isAlive) {
                        val exitCode = proc.exitValue()
                        val tail = synchronized(recentLogs) { recentLogs.takeLast(8).joinToString("\n") }
                        throw IllegalStateException("llama-server exited early (code $exitCode):\n$tail")
                    }
                    if (checkHealth(port, apiKey)) {
                        ready = true
                        break
                    }
                    val elapsedFraction = (1f - (deadlineMs - System.currentTimeMillis()).toFloat() / LOAD_TIMEOUT_MS)
                    onProgress((0.45f + elapsedFraction * 0.5f).coerceIn(0.45f, 0.95f), "Warming ${config.backend.shortLabel} backend...")
                    delay(350)
                }

                if (!ready) {
                    stopProcessLocked()
                    throw IllegalStateException("Timed out waiting for llama-server /health on ${config.backend.displayName}.")
                }

                val newState = EngineLoadState(
                    isLoaded = true,
                    modelId = model.id,
                    modelName = model.displayName,
                    config = config,
                    engineKind = engineName,
                    detail = "Bound to ${spec.host}:$port (${config.backend.shortLabel}, ${config.hexagonPowerMode.envValue})"
                )
                stateRef.set(newState)
                onProgress(1f, "Ready on ${config.backend.displayName}")
                newState
            }.onFailure { err ->
                stopProcessLocked()
                stateRef.set(EngineLoadState(engineKind = engineName, detail = err.message ?: "Load failed"))
            }
        }
    }

    override suspend fun unloadModel() {
        lifecycleMutex.withLock {
            withContext(Dispatchers.IO) {
                stopProcessLocked()
            }
        }
    }

    override fun streamChat(
        messages: List<ChatMessage>,
        sampling: SamplingSettings,
        config: ExecutionConfig
    ): Flow<EngineStreamEvent> = flow {
        val port = currentPort
        val apiKey = currentApiKey
        val proc = process
        if (proc == null || !proc.isAlive || port <= 0) {
            emit(EngineStreamEvent.Error("No model is currently loaded in llama-server.", recoverable = true))
            return@flow
        }

        cancelRequested.set(false)
        val startedNs = System.nanoTime()
        var firstTokenMs: Double? = null
        val fullText = StringBuilder()
        var lastMetrics: GenerationMetrics? = null
        var conn: HttpURLConnection? = null

        try {
            val url = URL("http://${ServerLaunchConfigBuilder.LOOPBACK_HOST}:$port/v1/chat/completions")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 120_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            activeConnection.set(conn)

            val payload = buildChatPayload(messages, sampling)
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                emit(EngineStreamEvent.Error("llama-server HTTP $code: ${errBody.take(300)}"))
                return@flow
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (cancelRequested.get()) break
                    val line = reader.readLine() ?: break
                    val chunk = SseStreamParser.parseLine(
                        line = line,
                        backendLabel = config.backend.shortLabel,
                        powerModeLabel = config.hexagonPowerMode.envValue,
                        contextLimitTokens = config.contextSize
                    ) ?: continue

                    if (!chunk.deltaText.isNullOrEmpty()) {
                        if (firstTokenMs == null) {
                            firstTokenMs = (System.nanoTime() - startedNs) / 1_000_000.0
                        }
                        fullText.append(chunk.deltaText)
                        emit(EngineStreamEvent.Token(chunk.deltaText, ttftMs = firstTokenMs))
                    }
                    if (chunk.metrics != null) {
                        lastMetrics = chunk.metrics.copy(
                            timeToFirstTokenMs = firstTokenMs ?: chunk.metrics.timeToFirstTokenMs
                        )
                    }
                    if (chunk.isDone) break
                }
            }

            val elapsedSec = ((System.nanoTime() - startedNs) / 1_000_000_000.0).coerceAtLeast(0.001)
            val finalMetrics = lastMetrics ?: GenerationMetrics(
                tokensPerSecond = (fullText.length / 3.5) / elapsedSec,
                timeToFirstTokenMs = firstTokenMs ?: 0.0,
                backendUsed = config.backend.shortLabel,
                powerModeUsed = config.hexagonPowerMode.envValue,
                contextLimitTokens = config.contextSize
            )
            emit(EngineStreamEvent.Completed(fullText.toString(), finalMetrics))
        } catch (t: Throwable) {
            if (!cancelRequested.get()) {
                emit(EngineStreamEvent.Error(t.message ?: "Streaming error during inference"))
            }
        } finally {
            activeConnection.compareAndSet(conn, null)
            runCatching { conn?.disconnect() }
        }
    }.flowOn(Dispatchers.IO)

    override fun cancelGeneration() {
        cancelRequested.set(true)
        runCatching { activeConnection.getAndSet(null)?.disconnect() }
    }

    override fun currentState(): EngineLoadState = stateRef.get()

    private fun stopProcessLocked() {
        cancelGeneration()
        val proc = process
        process = null
        currentPort = -1
        currentApiKey = ""
        if (proc != null && proc.isAlive) {
            proc.destroy()
            val exited = runCatching {
                val end = System.currentTimeMillis() + 1_500L
                while (proc.isAlive && System.currentTimeMillis() < end) {
                    Thread.sleep(50)
                }
                !proc.isAlive
            }.getOrDefault(false)
            if (!exited) proc.destroyForcibly()
        }
        stateRef.set(EngineLoadState(engineKind = engineName, detail = "Stopped"))
    }

    private fun checkHealth(port: Int, apiKey: String): Boolean {
        return runCatching {
            val url = URL("http://${ServerLaunchConfigBuilder.LOOPBACK_HOST}:$port/health")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 800
                readTimeout = 800
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            val code = conn.responseCode
            conn.disconnect()
            code == 200
        }.getOrDefault(false)
    }

    private fun pickFreeLoopbackPort(): Int = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use {
        it.localPort
    }

    private fun buildChatPayload(messages: List<ChatMessage>, sampling: SamplingSettings): String {
        val jsonMessages: JsonArray = buildJsonArray {
            if (sampling.systemPrompt.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", sampling.systemPrompt)
                })
            }
            messages.forEach { msg ->
                val role = when (msg.role) {
                    MessageRole.SYSTEM -> "system"
                    MessageRole.USER -> "user"
                    MessageRole.ASSISTANT -> "assistant"
                }
                add(buildJsonObject {
                    put("role", role)
                    put("content", msg.content)
                })
            }
        }
        val body: JsonObject = buildJsonObject {
            put("messages", jsonMessages)
            put("stream", true)
            put("max_tokens", sampling.maxTokens)
            put("temperature", sampling.temperature.toDouble())
            put("top_p", sampling.topP.toDouble())
            put("top_k", sampling.topK)
            put("repeat_penalty", sampling.repeatPenalty.toDouble())
            put("stream_options", buildJsonObject { put("include_usage", true) })
        }
        return body.toString()
    }

    private fun parseDeviceNames(rawOutput: String): List<String> {
        return rawOutput.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("Available devices", ignoreCase = true) }
            .mapNotNull { line ->
                val token = line.substringBefore(":").substringBefore(" ").trim()
                token.takeIf { it.isNotEmpty() }
            }
            .distinct()
            .toList()
    }

    companion object {
        private const val TAG = "LilTorchServerEngine"
        private const val LOAD_TIMEOUT_MS = 90_000L
    }
}
