package dev.openassist.core.engine

import dev.openassist.core.model.ChatMessage

/**
 * Drops assistant placeholders with no content and any unanswered user turns
 * other than the final prompt. An interrupted/cancelled request can leave a
 * user message with no assistant reply in the thread; without this cleanup the
 * model receives two consecutive user turns and answers the old one again.
 */
fun sanitizeChatHistory(messages: List<ChatMessage>): List<ChatMessage> {
    val cleaned = mutableListOf<ChatMessage>()
    messages.forEachIndexed { index, message ->
        if (message.role == "assistant" &&
            message.content.isBlank() &&
            message.toolCalls.isEmpty()
        ) {
            return@forEachIndexed
        }
        if (message.role == "user") {
            val next = messages.getOrNull(index + 1)
            val hasReply = next != null && next.role == "assistant" &&
                (next.content.isNotBlank() || next.toolCalls.isNotEmpty())
            val isFinalPrompt = index == messages.lastIndex
            if (!hasReply && !isFinalPrompt) return@forEachIndexed
        }
        cleaned += message
    }
    return cleaned
}
