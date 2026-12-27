package dev.openassist.core.model

import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderConfigTest {
    @Test
    fun `default prompt is tuned for a quick voice assistant`() {
        val prompt = ProviderConfig.DEFAULT_SYSTEM_PROMPT
        assertTrue(prompt.contains("fast, concise voice assistant"))
        assertTrue(prompt.contains("one short sentence"))
        assertTrue(prompt.contains("Never write multiple paragraphs"))
        assertTrue(prompt.contains("acknowledge_request"))
        assertTrue(prompt.contains("Never use em dashes"))
        assertTrue(prompt.contains("keep the spoken reply to a few words"))
    }

    @Test
    fun `default prompt requires lookup for potentially outdated information`() {
        val prompt = ProviderConfig.DEFAULT_SYSTEM_PROMPT
        assertTrue(prompt.contains("training data has a cutoff"))
        assertTrue(prompt.contains("web search"))
        assertTrue(prompt.contains("not out yet"))
        assertTrue(prompt.contains("search first"))
        assertTrue(prompt.contains("training cutoff") || prompt.contains("may be out of date"))
    }
}
