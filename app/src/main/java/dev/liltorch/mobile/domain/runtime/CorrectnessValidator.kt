package dev.liltorch.mobile.domain.runtime

import dev.liltorch.mobile.domain.model.BackendValidationResult
import dev.liltorch.mobile.domain.model.CorrectnessPrompt
import dev.liltorch.mobile.domain.model.CorrectnessPromptResult
import dev.liltorch.mobile.domain.model.ExecutionBackend

/**
 * Validates actual response quality BEFORE trusting hardware throughput numbers.
 * Specifically detects the known Hexagon NPU corruption signature (repeated numbers/tokens
 * observed when GGML_HEXAGON_NHMX is not set to 0 or Flash Attention is disabled).
 */
object CorrectnessValidator {

    val standardPrompts: List<CorrectnessPrompt> = listOf(
        CorrectnessPrompt(
            id = "math_add",
            prompt = "What is 17 plus 25? Reply concisely.",
            expectedDescription = "Expected to contain: 42",
            requiredSubstrings = listOf("42")
        ),
        CorrectnessPrompt(
            id = "math_mul",
            prompt = "What is 12 multiplied by 9? Reply concisely.",
            expectedDescription = "Expected to contain: 108",
            requiredSubstrings = listOf("108")
        ),
        CorrectnessPrompt(
            id = "geo_india",
            prompt = "What is the capital of India? Reply concisely.",
            expectedDescription = "Expected to contain: New Delhi",
            requiredSubstrings = listOf("new delhi")
        ),
        CorrectnessPrompt(
            id = "py_reverse",
            prompt = "Write a Python expression to reverse a string s.",
            expectedDescription = "Expected to contain: s[::-1]",
            requiredSubstrings = listOf("s[::-1]")
        ),
        CorrectnessPrompt(
            id = "ram_storage",
            prompt = "Explain how RAM and storage differ in four short sentences.",
            expectedDescription = "4 short sentences mentioning RAM and storage",
            requiredSubstrings = listOf("ram", "storage"),
            minSentences = 3,
            maxSentences = 6
        )
    )

    private val repeatedDigitRun = Regex("""(\b\d+\b(?:\s+|,\s*|\n+)){5,}""")
    private val repeatedTokenRun = Regex("""(\b\w+\b)(\s+\1){5,}""", RegexOption.IGNORE_CASE)

    /**
     * Detects degenerate/corrupted outputs such as repeated numbers or looping tokens.
     */
    fun detectCorruption(response: String): Boolean {
        val trimmed = response.trim()
        if (trimmed.isEmpty()) return true
        if (repeatedDigitRun.containsMatchIn(trimmed)) return true
        if (repeatedTokenRun.containsMatchIn(trimmed)) return true

        // High proportion of replacement characters indicates broken decoding/quant path
        val replacementCount = trimmed.count { it == '\uFFFD' }
        if (replacementCount >= 2 || replacementCount.toDouble() / trimmed.length > 0.05) {
            return true
        }

        // Check digit-only spam when prompt expects prose
        val alphaCount = trimmed.count { it.isLetter() }
        val digitCount = trimmed.count { it.isDigit() }
        if (trimmed.length >= 24 && digitCount > 0 && alphaCount == 0) {
            return true
        }

        // Check very low unique-token ratio on longer responses
        val tokens = trimmed.lowercase().split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (tokens.size >= 16) {
            val uniqueRatio = tokens.toSet().size.toDouble() / tokens.size.toDouble()
            if (uniqueRatio < 0.25) return true
        }

        return false
    }

    fun evaluatePrompt(
        prompt: CorrectnessPrompt,
        response: String,
        tokensPerSecond: Double,
        ttftMs: Double
    ): CorrectnessPromptResult {
        val corrupted = detectCorruption(response)
        if (corrupted) {
            return CorrectnessPromptResult(
                promptId = prompt.id,
                prompt = prompt.prompt,
                response = response,
                passed = false,
                reason = "Detected corrupted or repetitive output (check GGML_HEXAGON_NHMX=0 & Flash Attention)",
                corruptionDetected = true,
                tokensPerSecond = tokensPerSecond,
                ttftMs = ttftMs
            )
        }

        val normalized = response.lowercase().replace(" ", "")
        val lower = response.lowercase()
        val missing = prompt.requiredSubstrings.filter { needle ->
            val needleLower = needle.lowercase()
            if (needleLower.contains("[::-1]")) {
                !normalized.contains(needleLower)
            } else {
                !lower.contains(needleLower)
            }
        }

        if (missing.isNotEmpty()) {
            return CorrectnessPromptResult(
                promptId = prompt.id,
                prompt = prompt.prompt,
                response = response,
                passed = false,
                reason = "Missing expected token(s): ${missing.joinToString(", ")}",
                corruptionDetected = false,
                tokensPerSecond = tokensPerSecond,
                ttftMs = ttftMs
            )
        }

        if (prompt.minSentences > 0) {
            val sentenceCount = response.split(Regex("""[.!?]+""")).count { it.trim().isNotEmpty() }
            if (sentenceCount < prompt.minSentences || (prompt.maxSentences > 0 && sentenceCount > prompt.maxSentences)) {
                return CorrectnessPromptResult(
                    promptId = prompt.id,
                    prompt = prompt.prompt,
                    response = response,
                    passed = false,
                    reason = "Expected ~4 sentences, detected $sentenceCount",
                    corruptionDetected = false,
                    tokensPerSecond = tokensPerSecond,
                    ttftMs = ttftMs
                )
            }
        }

        return CorrectnessPromptResult(
            promptId = prompt.id,
            prompt = prompt.prompt,
            response = response,
            passed = true,
            reason = "Passed",
            corruptionDetected = false,
            tokensPerSecond = tokensPerSecond,
            ttftMs = ttftMs
        )
    }

    fun summarize(
        backend: ExecutionBackend,
        results: List<CorrectnessPromptResult>
    ): BackendValidationResult {
        val passedCount = results.count { it.passed }
        val total = results.size
        val anyCorrupt = results.any { it.corruptionDetected }
        val avgTps = results.map { it.tokensPerSecond }.filter { it > 0.0 }.average()
            .takeIf { !it.isNaN() }
        val allPassed = total > 0 && passedCount == total && !anyCorrupt
        val details = when {
            anyCorrupt -> "Corruption detected ($passedCount/$total passed); fallback recommended."
            allPassed -> "All $total correctness checks passed."
            else -> "$passedCount/$total checks passed."
        }
        return BackendValidationResult(
            backend = backend,
            attempted = true,
            initialized = results.isNotEmpty(),
            correctnessPassed = allPassed,
            passedCount = passedCount,
            totalCount = total,
            avgTokensPerSecond = avgTps,
            corruptionDetected = anyCorrupt,
            details = details
        )
    }
}
