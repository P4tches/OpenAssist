package dev.openassist.core.provider

import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.ProviderType
import dev.openassist.core.model.ThinkingLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderPresetsTest {
    @Test
    fun `contains all expected provider presets`() {
        assertEquals(
            listOf(
                "anthropic_generic",
                "openai_generic",
                "openai",
                "anthropic",
                "gemini",
                "deepseek",
                "openrouter",
                "groq",
                "mistral",
                "xai",
                "perplexity",
                "together",
                "fireworks",
                "cerebras",
                "huggingface",
                "github_models",
                "lmstudio",
                "llamacpp",
                "vllm"
            ),
            ProviderPresets.all.map { it.id }
        )
        assertEquals(
            listOf(
                "Anthropic API (Generic)",
                "OpenAI API (Generic)",
                "OpenAI",
                "Anthropic",
                "Google Gemini",
                "DeepSeek",
                "OpenRouter",
                "Groq",
                "Mistral",
                "xAI",
                "Perplexity",
                "Together AI",
                "Fireworks AI",
                "Cerebras",
                "Hugging Face",
                "GitHub Models",
                "LM Studio",
                "llama.cpp server",
                "vLLM"
            ),
            ProviderPresets.all.map { it.label }
        )
    }

    @Test
    fun `preset defaults match each provider`() {
        val openai = ProviderPresets.find(ProviderPresets.OPENAI)!!
        assertEquals(ProviderType.OPENAI, openai.providerType)
        assertEquals("https://api.openai.com/v1", openai.baseUrl)
        assertEquals("gpt-4o-mini", openai.defaultModel)

        val anthropic = ProviderPresets.find(ProviderPresets.ANTHROPIC)!!
        assertEquals(ProviderType.ANTHROPIC, anthropic.providerType)
        assertEquals("https://api.anthropic.com", anthropic.baseUrl)
        assertTrue(anthropic.defaultHeaders.containsKey("anthropic-version"))

        val deepseek = ProviderPresets.find(ProviderPresets.DEEPSEEK)!!
        assertEquals(ProviderType.OPENAI, deepseek.providerType)
        assertEquals("https://api.deepseek.com", deepseek.baseUrl)
        assertEquals("deepseek-chat", deepseek.defaultModel)

        val expectedOpenAi = mapOf(
            "openai" to "https://api.openai.com/v1",
            "gemini" to "https://generativelanguage.googleapis.com/v1beta/openai",
            "deepseek" to "https://api.deepseek.com",
            "openrouter" to "https://openrouter.ai/api/v1",
            "groq" to "https://api.groq.com/openai/v1",
            "mistral" to "https://api.mistral.ai/v1",
            "xai" to "https://api.x.ai/v1",
            "perplexity" to "https://api.perplexity.ai",
            "together" to "https://api.together.xyz/v1",
            "fireworks" to "https://api.fireworks.ai/inference/v1",
            "cerebras" to "https://api.cerebras.ai/v1",
            "huggingface" to "https://router.huggingface.co/v1",
            "github_models" to "https://models.inference.ai.azure.com",
            "lmstudio" to "http://localhost:1234/v1",
            "llamacpp" to "http://localhost:8080/v1",
            "vllm" to "http://localhost:8000/v1"
        )
        expectedOpenAi.forEach { (id, url) ->
            val preset = ProviderPresets.find(id)!!
            assertEquals("wrong type for $id", ProviderType.OPENAI, preset.providerType)
            assertEquals("wrong URL for $id", url, preset.baseUrl)
        }

        listOf(ProviderPresets.LM_STUDIO, ProviderPresets.LLAMA_CPP, ProviderPresets.VLLM).forEach { id ->
            assertTrue("$id should allow local HTTP", ProviderPresets.find(id)!!.defaultAllowInsecureTls)
        }

        val openaiGeneric = ProviderPresets.find(ProviderPresets.OPENAI_GENERIC)!!
        assertEquals(ProviderType.OPENAI, openaiGeneric.providerType)
        assertEquals("https://", openaiGeneric.baseUrl)

        val anthropicGeneric = ProviderPresets.find(ProviderPresets.ANTHROPIC_GENERIC)!!
        assertEquals(ProviderType.ANTHROPIC, anthropicGeneric.providerType)
        assertEquals("https://", anthropicGeneric.baseUrl)
    }

    @Test
    fun `applyTo updates connection fields but preserves user settings`() {
        val original = ProviderConfig(
            id = "p1",
            name = "My box",
            systemPrompt = "custom prompt",
            systemPromptCustom = true,
            temperature = 0.2,
            maxTokens = 2048,
            thinkingLevel = ThinkingLevel.LOW
        )
        val applied = ProviderPresets.find(ProviderPresets.DEEPSEEK)!!.applyTo(original)
        assertEquals("p1", applied.id)
        assertEquals("My box", applied.name)
        assertEquals("custom prompt", applied.systemPrompt)
        assertEquals(0.2, applied.temperature, 0.0)
        assertEquals(2048, applied.maxTokens)
        assertEquals(ThinkingLevel.LOW, applied.thinkingLevel)
        assertEquals("deepseek", applied.presetId)
        assertEquals(ProviderType.OPENAI, applied.type)
        assertEquals("https://api.deepseek.com", applied.baseUrl)
        assertEquals("deepseek-chat", applied.model)
    }

    @Test
    fun `infer recognizes saved presets and legacy profiles`() {
        val legacyOpenAi = ProviderConfig(
            name = "legacy",
            type = ProviderType.OPENAI,
            baseUrl = "https://api.openai.com/v1/",
            model = "gpt-4o-mini"
        )
        assertEquals(ProviderPresets.OPENAI, ProviderPresets.infer(legacyOpenAi)?.id)
        assertNull(ProviderPresets.find("does-not-exist"))
        assertNotNull(ProviderPresets.defaultPreset())
    }
}
