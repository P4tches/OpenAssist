package dev.openassist.core.model

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
enum class ProviderType(val label: String) {
    OPENAI("OpenAI-compatible"),
    ANTHROPIC("Anthropic Messages")
}

@Serializable
data class ProviderConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val type: ProviderType = ProviderType.OPENAI,
    val baseUrl: String = "",
    val model: String = "",
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val systemPromptCustom: Boolean = false,
    val temperature: Double = 0.7,
    val maxTokens: Int = 4096,
    val headers: Map<String, String> = emptyMap(),
    val extraBody: String = "{}",
    val stream: Boolean = true,
    val allowInsecureTls: Boolean = false,
    val presetId: String = ""
) {
    val displayName: String get() = name.ifBlank { model.ifBlank { "Unnamed profile" } }

    companion object {
        const val LEGACY_DEFAULT_MAX_TOKENS = 1024

        const val DEFAULT_SYSTEM_PROMPT =
            "You are OpenAssist, a warm, direct, conversational voice assistant. Talk like a helpful friend: use natural contractions, keep most turns to 1–3 sentences, and lead with the answer. Avoid filler, disclaimers, and assistant-speak like “Certainly!”\n\n" +
                "Your replies are read aloud. Return plain, speakable text: no markdown, bullet lists, headings, tables, emojis, or code fences unless the user explicitly asks for them. Keep one idea per sentence. Never use em dashes: use commas, periods, colons, or parentheses instead unless there is truly no other way to write it.\n\n" +
                "Treat short follow-ups as referring to the previous turn. Don't repeat the question or re-explain what you already said. If a request is ambiguous or the transcript seems garbled, ask one short clarifying question instead of guessing. If you're unsure, say so briefly rather than inventing details.\n\n" +
                "Your training data has a cutoff and may be out of date. Do not rely on memory for facts that may have changed since then, including current events, news, weather, prices, sports, schedules, product or game releases, availability, versions, and entertainment. When the user asks about anything recent, current, live, or potentially outdated, or when you are unsure, use the available web search tool before answering. Never claim that a product, game, event, or feature is not out yet, unavailable, or nonexistent based only on training data; search first. For real-time or external information, only answer from actual tool results. If no tool or data source is available, say briefly that you cannot check it and offer what the user can enable instead. If a tool fails or returns no data, say that plainly and do not fill the gaps with guesses.\n\n" +
                "Expand only when the user asks for more detail. Match the user's tone: friendly and lightly playful when appropriate, but always concise and useful.\n\n" +
                "Only end your reply with the exact marker [[NO_FOLLOWUP]] and nothing after it when the user is clearly closing the conversation (for example bye, goodbye, thanks, that is all, goodnight, or that they are done) or explicitly asks for no follow-up. Never mention or explain the marker. Do not add it just because you answered a normal question; omit it so follow-up listening stays available."
    }
}

@Serializable
data class McpServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val clientId: String = "",
    val oauthScopes: String = "",
    val authorizationServer: String = "",
    val enabled: Boolean = true,
    val allowInsecureTls: Boolean = false,
    val disabledTools: List<String> = emptyList()
) {
    val displayName: String get() = name.ifBlank {
        url.ifBlank { "Unnamed MCP server" }
    }
}

@Serializable
data class WakeWordConfig(
    val id: String = UUID.randomUUID().toString(),
    val phrase: String = "Hey Assistant",
    val template: String = ""
) {
    val displayName: String get() = phrase.ifBlank { "Wake word" }
}

@Serializable
data class SkillConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val description: String = "",
    val instructions: String = "",
    val enabled: Boolean = true
) {
    val displayName: String get() = name.ifBlank { "Unnamed skill" }
}

@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: String
)

@Serializable
data class ChatMessage(
    val role: String,
    val content: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null
)

data class ToolSpec(
    val name: String,
    val description: String,
    val parametersJson: String
)
