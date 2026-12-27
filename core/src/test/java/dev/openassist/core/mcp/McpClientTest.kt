package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpClientTest {
    @Test
    fun `lists tools using initialize handshake and session header`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setHeader("Mcp-Session-Id", "sess-1")
                    .setBody(
                        """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26","capabilities":{},"serverInfo":{"name":"test","version":"1"}}}"""
                    )
            )
            server.enqueue(MockResponse().setResponseCode(202))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"weather","description":"Get weather","inputSchema":{"type":"object","properties":{"city":{"type":"string"}}}}]}}"""
                    )
            )
            val config = McpServerConfig(
                name = "Test",
                url = server.url("/mcp").toString(),
                allowInsecureTls = true
            )
            val tools = McpClient().listTools(config)

            assertEquals(1, tools.size)
            assertEquals("weather", tools[0].name)
            assertEquals("Get weather", tools[0].description)
            assertTrue(tools[0].inputSchemaJson.contains("\"city\""))

            val initRequest = server.takeRequest()
            assertEquals("POST", initRequest.method)
            assertTrue(initRequest.body.readUtf8().contains("\"method\":\"initialize\""))

            val notificationRequest = server.takeRequest()
            assertEquals("sess-1", notificationRequest.getHeader("Mcp-Session-Id"))
            assertTrue(
                notificationRequest.body.readUtf8()
                    .contains("\"method\":\"notifications/initialized\"")
            )

            val listRequest = server.takeRequest()
            assertEquals("sess-1", listRequest.getHeader("Mcp-Session-Id"))
            assertEquals("2025-03-26", listRequest.getHeader("Mcp-Protocol-Version"))
            assertTrue(listRequest.body.readUtf8().contains("\"method\":\"tools/list\""))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `calls a tool over an SSE response stream`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setHeader("Mcp-Session-Id", "sess-2")
                    .setBody("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-11-25","capabilities":{}}}""")
            )
            server.enqueue(MockResponse().setResponseCode(202))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        "event: message\n" +
                            "data: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"sunny\"}]}}\n\n"
                    )
            )
            val config = McpServerConfig(
                name = "Weather",
                url = server.url("/mcp").toString(),
                headers = mapOf("Authorization" to "Bearer token"),
                allowInsecureTls = true
            )
            val result = McpClient().callTool(config, "weather", """{"city":"Paris"}""")

            assertEquals("sunny", result)
            val initRequest = server.takeRequest()
            assertTrue(initRequest.body.readUtf8().contains("initialize"))
            val notificationRequest = server.takeRequest()
            assertEquals("Bearer token", notificationRequest.getHeader("Authorization"))
            val callRequest = server.takeRequest()
            val body = callRequest.body.readUtf8()
            assertTrue(body.contains("\"method\":\"tools/call\""))
            assertTrue(body.contains("\"name\":\"weather\""))
            assertTrue(body.contains("\"city\":\"Paris\""))
        } finally {
            server.shutdown()
        }
    }
}
