package dev.liltorch.mobile.domain.runtime

import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.MessageRole

/**
 * Manages conservative dynamic context budgeting, Qwen ChatML prompt formatting,
 * and automatic conversation history trimming to avoid KV cache overflow on 8 GB phones.
 */
object ContextBudgetManager {

    const val DEFAULT_CONTEXT_SIZE = 1024
    const val MIN_CONTEXT_SIZE = 256
    const val MAX_SAFE_CONTEXT_ON_8GB = 4096
    const val DEFAULT_RESPONSE_RESERVE_TOKENS = 256

    /**
     * Conservative heuristic (~3.5 chars per token for English/code, safer than 4 chars/token).
     */
    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return ((text.length / 3.5) + 1).toInt().coerceAtLeast(1)
    }

    /**
     * Estimates dynamic safe context budget from available RAM and model size.
     * Defaults conservatively to 1024 tokens unless plenty of headroom exists and user requests more.
     */
    fun recommendContextSize(
        requestedContext: Int,
        availableRamBytes: Long,
        modelSizeBytes: Long,
        isBatterySaverOrLowBattery: Boolean
    ): Int {
        if (isBatterySaverOrLowBattery) {
            return requestedContext.coerceIn(MIN_CONTEXT_SIZE, 512)
        }
        val modelWorkingEstimate = (modelSizeBytes * 1.25).toLong()
        val headroomBytes = availableRamBytes - modelWorkingEstimate
        val maxAllowed = when {
            headroomBytes < 700L * 1024 * 1024 -> 512
            headroomBytes < 1_500L * 1024 * 1024 -> 1024
            headroomBytes < 2_500L * 1024 * 1024 -> 2048
            else -> MAX_SAFE_CONTEXT_ON_8GB
        }
        return requestedContext.coerceIn(MIN_CONTEXT_SIZE, maxAllowed)
    }

    /**
     * Trims oldest non-system messages so the remaining conversation plus response reserve
     * fits comfortably inside [contextLimitTokens]. Always preserves the latest user turn.
     */
    fun trimHistory(
        messages: List<ChatMessage>,
        systemPrompt: String,
        contextLimitTokens: Int,
        responseReserveTokens: Int = DEFAULT_RESPONSE_RESERVE_TOKENS
    ): List<ChatMessage> {
        val budget = (contextLimitTokens - responseReserveTokens - estimateTokens(systemPrompt) - 24)
            .coerceAtLeast(64)

        val eligible = messages.filter { !it.isError && it.role != MessageRole.SYSTEM && it.content.isNotBlank() }
        if (eligible.isEmpty()) return emptyList()

        val kept = ArrayDeque<ChatMessage>()
        var usedTokens = 0
        for (idx in eligible.lastIndex downTo 0) {
            val msg = eligible[idx]
            val cost = estimateTokens(msg.content) + 12 // ChatML role markers overhead
            if (kept.isEmpty() || usedTokens + cost <= budget) {
                kept.addFirst(msg)
                usedTokens += cost
            } else {
                break
            }
        }
        return kept.toList()
    }

    /**
     * Formats messages using exact Qwen2.5 ChatML template (validated for Hexagon NPU correctness).
     */
    fun formatQwenChatMl(systemPrompt: String, messages: List<ChatMessage>): String {
        val sb = StringBuilder()
        if (systemPrompt.isNotBlank()) {
            sb.append("<|im_start|>system\n")
            sb.append(systemPrompt.trim())
            sb.append("<|im_end|>\n")
        }
        for (msg in messages) {
            val role = when (msg.role) {
                MessageRole.SYSTEM -> "system"
                MessageRole.USER -> "user"
                MessageRole.ASSISTANT -> "assistant"
            }
            sb.append("<|im_start|>").append(role).append('\n')
            sb.append(msg.content.trim())
            sb.append("<|im_end|>\n")
        }
        sb.append("<|im_start|>assistant\n")
        return sb.toString()
    }

    /**
     * Produces bounded text for a message including validated local attachment metadata and
     * extracted UTF-8 previews (truncated to keep KV memory safe on 8 GB phones).
     */
    fun formatMessageWithAttachments(message: ChatMessage, maxAttachmentChars: Int = 1800): String {
        if (message.attachments.isEmpty()) return message.content
        val sb = StringBuilder()
        sb.append(message.content.trim())
        var remaining = maxAttachmentChars
        message.attachments.forEach { att ->
            sb.append("\n\n[Attached ").append(att.detectedFormat)
                .append(": ").append(att.displayName)
                .append(" (").append(att.sizeBytes).append(" bytes)]")
            val preview = att.extractedTextPreview
            if (!preview.isNullOrBlank() && remaining > 100) {
                val slice = preview.take(remaining)
                sb.append("\n---\n").append(slice).append("\n---")
                remaining -= slice.length
            }
        }
        return sb.toString().trim()
    }
}
