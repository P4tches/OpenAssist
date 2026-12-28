package dev.openassist.core.engine

import dev.openassist.core.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatHistorySanitizerTest {
    @Test
    fun `drops unanswered earlier user turn before the final prompt`() {
        val messages = listOf(
            ChatMessage("user", "Turn off the light in the kitchen"),
            ChatMessage("user", "Is it going to rain tomorrow?")
        )
        assertEquals(
            listOf(ChatMessage("user", "Is it going to rain tomorrow?")),
            sanitizeChatHistory(messages)
        )
    }

    @Test
    fun `keeps normal conversation and filters blank assistant placeholders`() {
        val messages = listOf(
            ChatMessage("user", "first"),
            ChatMessage("assistant", "answer"),
            ChatMessage("user", "second"),
            ChatMessage("assistant", "   "),
            ChatMessage("user", "third")
        )
        assertEquals(
            listOf(
                ChatMessage("user", "first"),
                ChatMessage("assistant", "answer"),
                ChatMessage("user", "third")
            ),
            sanitizeChatHistory(messages)
        )
    }
}
