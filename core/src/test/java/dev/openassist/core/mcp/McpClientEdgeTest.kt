package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class McpClientEdgeTest {
    @Test
    fun `http 500 during initialize surfaces an mcp error without fallback`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
            val error = failure {
                McpClient().listTools(config(server))
            }
            assertTrue(error.contains("HTTP 500: boom"))
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `malformed json response surfaces a protocol error`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(initResponse())
            server.enqueue(MockResponse().setResponseCode(202))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("{not valid json")
            )
            val error = failure {
                McpClient().listTools(config(server))
            }
            assertTrue(error.contains("did not match request id 2"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `json rpc method and generic errors surface messages`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(initResponse())
            server.enqueue(MockResponse().setResponseCode(202))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"jsonrpc":"2.0","id":2,"error":{"code":-32601,"message":"No such method"}}""")
            )
            val methodError = failure {
                McpClient().listTools(config(server))
            }
            assertTrue(methodError.contains("MCP method not found: No such method"))

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"jsonrpc":"2.0","id":1,"error":{"code":-32603,"message":"initialize failed"}}""")
            )
            val genericError = failure {
                McpClient().listTools(config(server))
            }
            assertTrue(genericError.contains("MCP error: initialize failed"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `unsupported negotiated protocol version is rejected`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"1999-01-01","capabilities":{},"serverInfo":{"name":"old","version":"1"}}}"""
                    )
            )
            val error = failure {
                McpClient().listTools(config(server))
            }
            assertTrue(error.contains("unsupported MCP protocol version: 1999-01-01"))
        } finally {
            server.shutdown()
        }
    }

    private fun config(server: MockWebServer) = McpServerConfig(
        name = "Edge",
        url = server.url("/mcp").toString(),
        allowInsecureTls = true
    )

    private fun initResponse(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setHeader("Mcp-Session-Id", "sess-edge")
        .setBody(
            """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-11-25","capabilities":{"tools":{}},"serverInfo":{"name":"edge","version":"1"}}}"""
        )

    private suspend fun failure(block: suspend () -> Unit): String = try {
        block()
        fail("Expected MCP request to fail")
        ""
    } catch (e: McpException) {
        e.message.orEmpty()
    }
}
