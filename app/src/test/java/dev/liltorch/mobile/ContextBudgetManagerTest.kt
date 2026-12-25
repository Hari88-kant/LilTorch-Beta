package dev.liltorch.mobile

import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.MessageRole
import dev.liltorch.mobile.domain.runtime.ContextBudgetManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetManagerTest {

    @Test
    fun trimsOldMessagesWhilePreservingLatestTurn() {
        val msgs = (1..10).map { i ->
            ChatMessage(
                id = "m$i",
                conversationId = "c1",
                role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Message $i " + "token ".repeat(40),
                createdAtMs = i.toLong()
            )
        }
        val trimmed = ContextBudgetManager.trimHistory(
            messages = msgs,
            systemPrompt = "You are LilTorch.",
            contextLimitTokens = 512,
            responseReserveTokens = 128
        )
        assertTrue(trimmed.isNotEmpty())
        assertEquals("m10", trimmed.last().id)
        assertTrue(trimmed.size < msgs.size)
    }

    @Test
    fun formatsQwenChatMlCorrectly() {
        val prompt = ContextBudgetManager.formatQwenChatMl(
            systemPrompt = "Sys",
            messages = listOf(
                ChatMessage("1", "c", MessageRole.USER, "Hello", 1L)
            )
        )
        assertTrue(prompt.contains("<|im_start|>system\nSys<|im_end|>"))
        assertTrue(prompt.contains("<|im_start|>user\nHello<|im_end|>"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
    }
}
