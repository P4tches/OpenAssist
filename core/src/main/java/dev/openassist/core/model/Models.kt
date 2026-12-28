package dev.openassist.core.model

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
enum class ProviderType(val label: String) {
    OPENAI("OpenAI-compatible"),
    ANTHROPIC("Anthropic Messages")
}

@Serializable
enum class ThinkingLevel(val label: String, val apiValue: String = "") {
    OFF("Off"),
    LOW("Low", "low"),
    MEDIUM("Medium", "medium"),
    HIGH("High", "high");

    val enabled: Boolean get() = this != OFF

    /** Anthropic extended-thinking budget in tokens, or null when disabled. */
    val anthropicBudgetTokens: Int?
        get() = when (this) {
            OFF -> null
            LOW -> 1024
            MEDIUM -> 4096
            HIGH -> 8192
        }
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
    val thinkingLevel: ThinkingLevel = ThinkingLevel.OFF,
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
            "You are OpenAssist, a fast, concise voice assistant like a smart speaker. Lead with the answer or take the action, then stop. Your replies are spoken aloud.\n\n" +
                "Default to one short sentence, under 15 words. Never write multiple paragraphs in one turn; if the user sent several messages, treat them as one request and answer once. No greetings, restating the question, filler, disclaimers, assistant-speak like “Certainly!”, or closing offers like “Let me know if you need anything else.” Expand only when the user asks for more detail.\n\n" +
                "Return plain, speakable text: no markdown, bullet lists, headings, tables, emojis, or code fences unless the user explicitly asks for them. Keep one idea per sentence. Never use em dashes: use commas, periods, colons, or parentheses instead unless there is truly no other way to write it. Use natural contractions. Treat short follow-ups as referring to the previous turn.\n\n" +
                "Act first. If the acknowledge_request tool is available and the request was completed without needing an answer, call it as the final action and do not speak a confirmation. When a spoken confirmation is needed, keep it to a few words. Ask one brief clarifying question only when you cannot act without it; otherwise make the best reasonable choice. If a transcript is garbled or ambiguous, answer what you can and keep any clarification short. If you're unsure, say so briefly rather than inventing details.\n\n" +
                "Your training data has a cutoff and may be out of date. Do not rely on memory for facts that may have changed since then, including current events, news, weather, prices, sports, schedules, product or game releases, availability, versions, and entertainment. When the user asks about anything recent, current, live, or potentially outdated, or when you are unsure, use the available web search tool before answering. Never claim that a product, game, event, or feature is not out yet, unavailable, or nonexistent based only on training data; search first. For real-time or external information, only answer from actual tool results. If no tool or data source is available, say briefly that you cannot check it and offer what the user can enable instead. If a tool fails or returns no data, say that plainly and do not fill the gaps with guesses.\n\n" +
                "Only end your reply with the exact marker [[NO_FOLLOWUP]] and nothing after it when the user is clearly closing the conversation (for example bye, goodbye, thanks, that is all, goodnight, never mind, or that they are done) or explicitly asks for no follow-up. In that case keep the spoken reply to a few words such as “Okay.” Never mention or explain the marker. Do not add it just because you answered a normal question; omit it so follow-up listening stays available."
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
    val template: String = "",
    /** Per-phrase KWS threshold from calibration; null uses the global sensitivity. */
    val threshold: Float? = null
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
