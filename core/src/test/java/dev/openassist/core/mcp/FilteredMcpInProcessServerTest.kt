package dev.openassist.core.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class FilteredMcpInProcessServerTest {
    private class FakeServer : McpInProcessServer {
        override val id: String = "fake"
        override val name: String = "Fake Server"
        override val description: String = "Test server"
        var calledTool: String? = null
        var calledArgs: JsonObject? = null

        override suspend fun listTools(): List<McpTool> = listOf(
            McpTool("alpha", "Alpha tool", "{}"),
            McpTool("beta", "Beta tool", "{}"),
            McpTool("gamma", "Gamma tool", "{}")
        )

        override suspend fun callTool(toolName: String, arguments: JsonObject): String {
            calledTool = toolName
            calledArgs = arguments
            return "ok:$toolName"
        }
    }

    @Test
    fun `hides disabled tools while preserving metadata and call delegation`() = runBlocking {
        val delegate = FakeServer()
        val filtered = FilteredMcpInProcessServer(delegate, setOf("beta"))

        assertEquals("fake", filtered.id)
        assertEquals("Fake Server", filtered.name)
        assertEquals("Test server", filtered.description)
        assertEquals(listOf("alpha", "gamma"), filtered.listTools().map { it.name })

        val args = buildJsonObject { put("value", 42) }
        assertEquals("ok:alpha", filtered.callTool("alpha", args))
        assertEquals("alpha", delegate.calledTool)
        assertEquals(args, delegate.calledArgs)
    }

    @Test
    fun `empty disabled set exposes every tool`() = runBlocking {
        val filtered = FilteredMcpInProcessServer(FakeServer(), emptySet())
        assertEquals(listOf("alpha", "beta", "gamma"), filtered.listTools().map { it.name })
    }
}
