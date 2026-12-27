package dev.openassist.core.provider

import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.ProviderType

/**
 * Modular provider preset: default endpoint/API type/headers/options for one
 * provider. Adding a new provider (or handling a small protocol difference)
 * starts here instead of scattering special cases through the UI or client.
 */
data class ProviderPreset(
    val id: String,
    val label: String,
    val description: String,
    val providerType: ProviderType,
    val baseUrl: String,
    val defaultModel: String = "",
    val defaultHeaders: Map<String, String> = emptyMap(),
    val defaultExtraBody: String = "{}",
    val defaultStream: Boolean = true,
    val defaultAllowInsecureTls: Boolean = false,
    val notes: String = ""
) {
    /** Applies this preset's connection/API defaults while preserving user prompt/tuning/key/name. */
    fun applyTo(profile: ProviderConfig): ProviderConfig = profile.copy(
        presetId = id,
        type = providerType,
        baseUrl = baseUrl,
        model = defaultModel,
        headers = defaultHeaders,
        extraBody = defaultExtraBody,
        stream = defaultStream,
        allowInsecureTls = defaultAllowInsecureTls
    )
}

object ProviderPresets {
    const val OPENAI = "openai"
    const val ANTHROPIC = "anthropic"
    const val DEEPSEEK = "deepseek"
    const val LM_STUDIO = "lmstudio"
    const val GEMINI = "gemini"
    const val OPENROUTER = "openrouter"
    const val GROQ = "groq"
    const val MISTRAL = "mistral"
    const val XAI = "xai"
    const val PERPLEXITY = "perplexity"
    const val TOGETHER = "together"
    const val FIREWORKS = "fireworks"
    const val CEREBRAS = "cerebras"
    const val HUGGINGFACE = "huggingface"
    const val GITHUB_MODELS = "github_models"
    const val LLAMA_CPP = "llamacpp"
    const val VLLM = "vllm"
    const val OPENAI_GENERIC = "openai_generic"
    const val ANTHROPIC_GENERIC = "anthropic_generic"

    val all: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = ANTHROPIC_GENERIC,
            label = "Anthropic API (Generic)",
            description = "Any Anthropic Messages-compatible host.",
            providerType = ProviderType.ANTHROPIC,
            baseUrl = "https://",
            defaultModel = "",
            defaultHeaders = mapOf("anthropic-version" to "2023-06-01"),
            notes = "Enter the host base URL. /v1/messages is appended automatically and anthropic-version defaults to 2023-06-01."
        ),
        ProviderPreset(
            id = OPENAI_GENERIC,
            label = "OpenAI API (Generic)",
            description = "Any OpenAI-compatible Chat Completions host.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://",
            defaultModel = "",
            notes = "Enter the host base URL, e.g. https://host/v1 or http://host:8080/v1. /v1 is appended automatically if omitted. Supports custom headers and extraBody."
        ),
        ProviderPreset(
            id = OPENAI,
            label = "OpenAI",
            description = "Official OpenAI Chat Completions API.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini",
            notes = "Uses Bearer API key authentication. Tap Fetch models to choose a model available to your key."
        ),
        ProviderPreset(
            id = ANTHROPIC,
            label = "Anthropic",
            description = "Official Anthropic Messages API.",
            providerType = ProviderType.ANTHROPIC,
            baseUrl = "https://api.anthropic.com",
            defaultModel = "claude-sonnet-4-20250514",
            defaultHeaders = mapOf("anthropic-version" to "2023-06-01"),
            notes = "Uses x-api-key authentication and Anthropic's /v1/messages format. Tap Fetch models to list models."
        ),
        ProviderPreset(
            id = GEMINI,
            label = "Google Gemini",
            description = "Gemini via Google's OpenAI-compatible endpoint.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            defaultModel = "",
            notes = "Uses a Google AI Studio API key. Tap Fetch models to choose an available Gemini model."
        ),
        ProviderPreset(
            id = DEEPSEEK,
            label = "DeepSeek",
            description = "DeepSeek's OpenAI-compatible API.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.deepseek.com",
            defaultModel = "deepseek-chat",
            notes = "OpenAI-compatible endpoint; /v1 is appended automatically. Supports deepseek-chat and deepseek-reasoner."
        ),
        ProviderPreset(
            id = OPENROUTER,
            label = "OpenRouter",
            description = "Gateway to many cloud models via one API key.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "",
            notes = "OpenAI-compatible API. Fetch models, then use Search in the model picker to find one."
        ),
        ProviderPreset(
            id = GROQ,
            label = "Groq",
            description = "Low-latency hosted inference from Groq.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "",
            notes = "OpenAI-compatible API. Tap Fetch models to choose a hosted model."
        ),
        ProviderPreset(
            id = MISTRAL,
            label = "Mistral",
            description = "Mistral AI's OpenAI-compatible API.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.mistral.ai/v1",
            defaultModel = "",
            notes = "OpenAI-compatible API. Tap Fetch models to choose a Mistral model."
        ),
        ProviderPreset(
            id = XAI,
            label = "xAI",
            description = "xAI Grok API via the OpenAI-compatible endpoint.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.x.ai/v1",
            defaultModel = "",
            notes = "OpenAI-compatible API. Tap Fetch models to choose a Grok model."
        ),
        ProviderPreset(
            id = PERPLEXITY,
            label = "Perplexity",
            description = "Perplexity's OpenAI-compatible chat API.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.perplexity.ai",
            defaultModel = "",
            notes = "Perplexity's API uses no /v1 prefix. Tap Fetch models or enter a model such as sonar."
        ),
        ProviderPreset(
            id = TOGETHER,
            label = "Together AI",
            description = "Open-source models hosted by Together AI.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.together.xyz/v1",
            defaultModel = "",
            notes = "OpenAI-compatible API. Tap Fetch models to choose a hosted model."
        ),
        ProviderPreset(
            id = FIREWORKS,
            label = "Fireworks AI",
            description = "Fast hosted inference from Fireworks AI.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.fireworks.ai/inference/v1",
            defaultModel = "",
            notes = "OpenAI-compatible API. Tap Fetch models to choose a model."
        ),
        ProviderPreset(
            id = CEREBRAS,
            label = "Cerebras",
            description = "Fast inference on Cerebras hardware.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://api.cerebras.ai/v1",
            defaultModel = "",
            notes = "OpenAI-compatible API. Tap Fetch models to choose a model."
        ),
        ProviderPreset(
            id = HUGGINGFACE,
            label = "Hugging Face",
            description = "Hugging Face Inference Providers router.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://router.huggingface.co/v1",
            defaultModel = "",
            notes = "OpenAI-compatible router. Uses a Hugging Face access token. Fetch models and search for a model ID."
        ),
        ProviderPreset(
            id = GITHUB_MODELS,
            label = "GitHub Models",
            description = "GitHub Models inference API.",
            providerType = ProviderType.OPENAI,
            baseUrl = "https://models.inference.ai.azure.com",
            defaultModel = "",
            notes = "OpenAI-compatible endpoint using a GitHub token. Uses no /v1 prefix. Tap Fetch models or enter a catalog model name."
        ),
        ProviderPreset(
            id = LM_STUDIO,
            label = "LM Studio",
            description = "Local LM Studio server (OpenAI-compatible).",
            providerType = ProviderType.OPENAI,
            baseUrl = "http://localhost:1234/v1",
            defaultModel = "",
            defaultAllowInsecureTls = true,
            notes = "LM Studio defaults to port 1234. Plain HTTP needs Allow insecure connections enabled. Update localhost/port to match the machine running LM Studio. API key is optional."
        ),
        ProviderPreset(
            id = LLAMA_CPP,
            label = "llama.cpp server",
            description = "Local llama.cpp server (OpenAI-compatible).",
            providerType = ProviderType.OPENAI,
            baseUrl = "http://localhost:8080/v1",
            defaultModel = "",
            defaultAllowInsecureTls = true,
            notes = "llama.cpp server defaults to port 8080. Update localhost/port to match your server. Plain HTTP needs Allow insecure connections enabled. API key is optional."
        ),
        ProviderPreset(
            id = VLLM,
            label = "vLLM",
            description = "Local vLLM OpenAI-compatible server.",
            providerType = ProviderType.OPENAI,
            baseUrl = "http://localhost:8000/v1",
            defaultModel = "",
            defaultAllowInsecureTls = true,
            notes = "vLLM defaults to port 8000. Update localhost/port to match your server. Plain HTTP needs Allow insecure connections enabled. API key is optional."
        )
    )

    fun find(id: String?): ProviderPreset? =
        all.firstOrNull { it.id == id }

    fun defaultPreset(): ProviderPreset = find(OPENAI_GENERIC)!!

    /** Best-effort preset inference for profiles saved before presetId existed. */
    fun infer(profile: ProviderConfig): ProviderPreset? {
        find(profile.presetId)?.let { return it }
        val normalized = profile.baseUrl.trim().trimEnd('/')
        return all.firstOrNull { preset ->
            preset.providerType == profile.type &&
                preset.baseUrl.trim().trimEnd('/') == normalized &&
                preset.baseUrl != "https://"
        }
    }
}
