package dev.openassist.core.provider

import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.mcp.McpClient
import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.shell.ShellExecutor
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEngineMcpTest {
    @Test
    fun `discovers and executes MCP tools alongside shell`() = runBlocking {
        val providerServer = MockWebServer()
        val mcpServer = MockWebServer()
        providerServer.start()
        mcpServer.start()
        try {
            providerServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"mcp_Demo_echo","arguments":"{\"text\":\"hi\"}"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

"""
                    )
            )
            providerServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        """data: {"choices":[{"delta":{"content":"Done MCP!"}}]}

data: [DONE]

"""
                    )
            )
            // initialize + tools/list handshake (the session is reused for tools/call)
            mcpServer.enqueue(
                jsonRpc(
                    id = 1,
                    result = """{"protocolVersion":"2025-11-25","capabilities":{"tools":{}}}""",
                    session = "s1"
                )
            )
            mcpServer.enqueue(MockResponse().setResponseCode(202))
            mcpServer.enqueue(
                jsonRpc(
                    id = 2,
                    result = """{"tools":[{"name":"echo","description":"Echo text","inputSchema":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}}]}"""
                )
            )
            // tools/call reuses the same session (request id 3)
            mcpServer.enqueue(
                jsonRpc(
                    id = 3,
                    result = """{"content":[{"type":"text","text":"mcp-result"}]}"""
                )
            )

            val config = ProviderConfig(
                name = "test",
                baseUrl = providerServer.url("/v1").toString(),
                model = "m",
                allowInsecureTls = true
            )
            val temp = Files.createTempDirectory("openassist-mcp-test").toFile()
            val engine = ChatEngine(
                ProviderClient(),
                ShellExecutor(File(temp, "conversation_workspaces")),
                mcp = McpClient()
            )
            val texts = StringBuilder()
            val toolCounts = mutableListOf<Int>()
            engine.run(
                config = config,
                apiKey = "k",
                history = listOf(ChatMessage("user", "use echo")),
                allowShell = false,
                onText = { texts.append(it) },
                onToolCall = { toolCounts.add(it) },
                mcpServers = listOf(
                    McpServerConfig(
                        name = "Demo",
                        url = mcpServer.url("/mcp").toString(),
                        allowInsecureTls = true
                    )
                )
            )

            assertTrue(texts.toString().contains("Done MCP!"))
            assertEquals(1, toolCounts.last())
            val firstProviderRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(firstProviderRequest.contains("mcp_Demo_echo"))
            assertTrue(firstProviderRequest.contains("Echo text"))
            assertTrue(!firstProviderRequest.contains("run_shell"))
            val secondProviderRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(secondProviderRequest.contains("\"role\":\"tool\""))
            assertTrue(secondProviderRequest.contains("mcp-result"))
        } finally {
            providerServer.shutdown()
            mcpServer.shutdown()
        }
    }

    @Test
    fun `disabled MCP tools are not offered to the provider`() = runBlocking {
        val providerServer = MockWebServer()
        val mcpServer = MockWebServer()
        providerServer.start()
        mcpServer.start()
        try {
            providerServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        """data: {"choices":[{"delta":{"content":"No tools needed."}}]}

data: [DONE]

"""
                    )
            )
            mcpServer.enqueue(
                jsonRpc(
                    id = 1,
                    result = """{"protocolVersion":"2025-11-25","capabilities":{"tools":{}}}""",
                    session = "s1"
                )
            )
            mcpServer.enqueue(MockResponse().setResponseCode(202))
            mcpServer.enqueue(
                jsonRpc(
                    id = 2,
                    result = """{"tools":[{"name":"echo","description":"Echo text","inputSchema":{"type":"object","properties":{"text":{"type":"string"}}}}]}"""
                )
            )

            val config = ProviderConfig(
                name = "test",
                baseUrl = providerServer.url("/v1").toString(),
                model = "m",
                allowInsecureTls = true
            )
            val temp = Files.createTempDirectory("openassist-mcp-disabled-test").toFile()
            val engine = ChatEngine(
                ProviderClient(),
                ShellExecutor(File(temp, "conversation_workspaces")),
                mcp = McpClient()
            )
            val texts = StringBuilder()
            engine.run(
                config = config,
                apiKey = "k",
                history = listOf(ChatMessage("user", "hello")),
                allowShell = false,
                onText = { texts.append(it) },
                mcpServers = listOf(
                    McpServerConfig(
                        name = "Demo",
                        url = mcpServer.url("/mcp").toString(),
                        allowInsecureTls = true,
                        disabledTools = listOf("echo")
                    )
                )
            )

            assertTrue(texts.toString().contains("No tools needed."))
            val providerRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(!providerRequest.contains("mcp_Demo_echo"))
        } finally {
            providerServer.shutdown()
            mcpServer.shutdown()
        }
    }

    @Test
    fun `executes independent in-process tool calls concurrently`() = runBlocking {
        val providerServer = MockWebServer()
        providerServer.start()
        try {
            providerServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_a","function":{"name":"mcp_alpha_ping","arguments":"{}"}},{"index":1,"id":"call_b","function":{"name":"mcp_beta_ping","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

"""
                    )
            )
            providerServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        """data: {"choices":[{"delta":{"content":"Both done."}}]}

data: [DONE]

"""
                    )
            )
            val config = ProviderConfig(
                name = "test",
                baseUrl = providerServer.url("/v1").toString(),
                model = "m",
                allowInsecureTls = true
            )
            val temp = Files.createTempDirectory("openassist-parallel-tools-test").toFile()
            val engine = ChatEngine(
                ProviderClient(),
                ShellExecutor(File(temp, "conversation_workspaces")),
                mcp = McpClient()
            )
            val started = AtomicInteger(0)
            val bothStarted = CompletableDeferred<Unit>()
            val texts = StringBuilder()
            engine.run(
                config = config,
                apiKey = "k",
                history = listOf(ChatMessage("user", "ping both")),
                allowShell = false,
                onText = { texts.append(it) },
                inProcessServers = listOf(
                    BarrierServer("alpha", "Alpha", started, bothStarted),
                    BarrierServer("beta", "Beta", started, bothStarted)
                )
            )
            assertTrue(texts.toString().contains("Both done."))
            providerServer.takeRequest()
            val second = providerServer.takeRequest().body.readUtf8()
            assertTrue(second.contains("alpha"))
            assertTrue(second.contains("beta"))
        } finally {
            providerServer.shutdown()
        }
    }

    private class BarrierServer(
        override val id: String,
        override val name: String,
        private val started: AtomicInteger,
        private val bothStarted: CompletableDeferred<Unit>
    ) : McpInProcessServer {
        override val description: String = "Test server"

        override suspend fun listTools(): List<McpTool> = listOf(
            McpTool("ping", "Ping", "{\"type\":\"object\",\"properties\":{}}")
        )

        override suspend fun callTool(toolName: String, arguments: JsonObject): String {
            if (started.incrementAndGet() == 2) bothStarted.complete(Unit)
            withTimeout(1_500L) { bothStarted.await() }
            return """{"ok":true,"server":"$id"}"""
        }
    }

    private fun jsonRpc(id: Int, result: String, session: String? = null): MockResponse {
        val response = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
        if (session != null) response.setHeader("Mcp-Session-Id", session)
        return response
    }
}
