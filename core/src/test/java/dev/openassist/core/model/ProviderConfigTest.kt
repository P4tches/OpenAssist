package dev.openassist.core.model

import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderConfigTest {
    @Test
    fun `thinking is off by default`() {
        val config = ProviderConfig()
        assertTrue(config.thinkingLevel == ThinkingLevel.OFF)
        assertTrue(!config.thinkingLevel.enabled)
        assertTrue(config.thinkingLevel.anthropicBudgetTokens == null)
    }

    @Test
    fun `default prompt carries the voice assistant and follow-up contracts`() {
        val prompt = ProviderConfig.DEFAULT_SYSTEM_PROMPT.lowercase()
        assertTrue(prompt.contains("voice assistant"))
        assertTrue(prompt.contains("concise"))
        assertTrue(prompt.contains("spoken aloud"))
        assertTrue(prompt.contains("markdown"))
        assertTrue(prompt.contains("acknowledge_request"))
        assertTrue(prompt.contains("[[no_followup]]"))
        assertTrue(prompt.contains("em dash"))
    }

    @Test
    fun `default prompt requires lookup for potentially outdated information`() {
        val prompt = ProviderConfig.DEFAULT_SYSTEM_PROMPT.lowercase()
        assertTrue(prompt.contains("training"))
        assertTrue(prompt.contains("web search"))
        assertTrue(prompt.contains("search first"))
        assertTrue(prompt.contains("outdated") || prompt.contains("out of date"))
    }
}
