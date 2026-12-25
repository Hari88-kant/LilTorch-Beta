package dev.liltorch.mobile.engine

import dev.liltorch.mobile.domain.model.GenerationMetrics
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure Kotlin parser for llama-server b13630 `/v1/chat/completions` SSE chunks.
 * Extracts streamed delta text and final `timings` object verbatim.
 */
object SseStreamParser {

    private val json = Json { ignoreUnknownKeys = true }

    data class ParsedChunk(
        val deltaText: String? = null,
        val isDone: Boolean = false,
        val metrics: GenerationMetrics? = null,
        val finishReason: String? = null
    )

    fun parseLine(
        line: String,
        backendLabel: String = "",
        powerModeLabel: String = "",
        contextLimitTokens: Int = 1024
    ): ParsedChunk? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("data:")) return null
        val payload = trimmed.removePrefix("data:").trim()
        if (payload == "[DONE]") return ParsedChunk(isDone = true)

        val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null

        val choices = obj["choices"]?.jsonArray
        val firstChoice = choices?.firstOrNull()?.jsonObject
        val deltaText = firstChoice?.get("delta")?.jsonObject?.get("content")?.jsonPrimitive?.content
        val finishReason = firstChoice?.get("finish_reason")?.jsonPrimitive?.takeIf { !it.isString || it.content != "null" }?.content

        val timingsObj = obj["timings"]?.jsonObject
        val metrics = timingsObj?.let { t ->
            val promptN = t["prompt_n"]?.jsonPrimitive?.intOrNull ?: 0
            val cacheN = t["cache_n"]?.jsonPrimitive?.intOrNull ?: 0
            val predictedN = t["predicted_n"]?.jsonPrimitive?.intOrNull ?: 0
            val promptMs = t["prompt_ms"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val promptTps = t["prompt_per_second"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val predictedTps = t["predicted_per_second"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            GenerationMetrics(
                tokensPerSecond = predictedTps,
                promptTokensPerSecond = promptTps,
                timeToFirstTokenMs = promptMs,
                promptTokens = promptN,
                cachedPromptTokens = cacheN,
                generatedTokens = predictedN,
                contextUsedTokens = promptN + cacheN + predictedN,
                contextLimitTokens = contextLimitTokens,
                backendUsed = backendLabel,
                powerModeUsed = powerModeLabel
            )
        }

        return ParsedChunk(
            deltaText = deltaText,
            isDone = false,
            metrics = metrics,
            finishReason = finishReason
        )
    }
}
