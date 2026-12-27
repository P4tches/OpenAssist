package dev.openassist.core.device

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchToolDescriptionTest {
    @Test
    fun `web search tool description covers current and potentially outdated info`() = runBlocking {
        val description = WebSearchMcpServer().listTools()
            .first { it.name == "web_search" }
            .description
        assertTrue(description.contains("training cutoff"))
        assertTrue(description.contains("releases"))
        assertTrue(description.contains("availability"))
    }
}
