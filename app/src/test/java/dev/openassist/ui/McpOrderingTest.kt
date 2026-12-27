package dev.openassist.ui

import dev.openassist.core.model.McpServerConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class McpOrderingTest {
    private val zebra = McpServerConfig(id = "z", name = "Zebra", url = "https://z.example")
    private val alpha = McpServerConfig(id = "a", name = "alpha", url = "https://a.example")
    private val beta = McpServerConfig(id = "b", name = "Beta", url = "https://b.example")

    @Test
    fun `sorts MCP servers alphabetically case-insensitively`() {
        assertEquals(
            listOf("a", "b", "z"),
            sortMcpServersAlphabetically(listOf(zebra, beta, alpha)).map { it.id }
        )
    }

    @Test
    fun `uses url as a stable tie breaker for equal display names`() {
        val secondUrl = McpServerConfig(id = "a2", name = "alpha", url = "https://b.example")
        assertEquals(
            listOf("a", "a2"),
            sortMcpServersAlphabetically(listOf(secondUrl, alpha)).map { it.id }
        )
    }
}
