package dev.openassist.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSearchTest {
    private val models = listOf(
        "anthropic/claude-sonnet-4",
        "openai/gpt-4o-mini",
        "meta-llama/llama-3.3-70b-instruct",
        "qwen/qwen-2.5-72b-instruct"
    )

    @Test
    fun `blank query returns every model`() {
        assertEquals(models, filterModelNames(models, ""))
        assertEquals(models, filterModelNames(models, "   "))
    }

    @Test
    fun `filters case insensitively across provider and model name`() {
        assertEquals(
            listOf("meta-llama/llama-3.3-70b-instruct"),
            filterModelNames(models, "LLAMA")
        )
        assertEquals(
            listOf("openai/gpt-4o-mini"),
            filterModelNames(models, "  gpt-4o ")
        )
        assertEquals(
            listOf("qwen/qwen-2.5-72b-instruct"),
            filterModelNames(models, "qwen")
        )
    }

    @Test
    fun `unmatched query returns empty list`() {
        assertTrue(filterModelNames(models, "does-not-exist").isEmpty())
    }
}
