package dev.openassist.core.provider

import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.mcp.McpClient
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.shell.ShellExecutor
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEngineRegressionTest {
    private fun sseText(text: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody("""data: {"choices":[{"delta":{"content":"$text"}}]}

data: [DONE]

""")

    private fun sseToolCall(id: String, name: String, argumentsJson: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream")
            .setBody(
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","function":{"name":"$name","arguments":"$argumentsJson"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

"""
            )

    private fun providerConfig(server: MockWebServer) = ProviderConfig(
        name = "test",
        baseUrl = server.url("/v1").toString(),
        model = "m",
        allowInsecureTls = true
    )

    private fun tempEngine(): Pair<ChatEngine, File> {
        val temp = Files.createTempDirectory("openassist-engine-test").toFile()
        return ChatEngine(
            ProviderClient(),
            ShellExecutor(File(temp, "conversation_workspaces")),
            mcp = McpClient()
        ) to temp
    }

    @Test
    fun `disabled shell is not advertised and tool call gets an error`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val (engine, temp) = tempEngine()
        try {
            server.enqueue(
                sseToolCall("call_1", "run_shell", "{\\\"command\\\":\\\"echo nope\\\"}")
            )
            server.enqueue(sseText("Handled."))
            val texts = StringBuilder()
            engine.run(
                config = providerConfig(server),
                apiKey = "k",
                history = listOf(ChatMessage("user", "do it")),
                allowShell = false,
                onText = { texts.append(it) }
            )
            assertTrue(texts.toString().contains("Handled."))
            val firstRequest = server.takeRequest().body.readUtf8()
            assertFalse(firstRequest.contains("\"run_shell\""))
            val secondRequest = server.takeRequest().body.readUtf8()
            assertTrue(secondRequest.contains("Shell commands are disabled in Settings"))
        } finally {
            server.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `unknown tool call reports an error instead of crashing`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val (engine, temp) = tempEngine()
        try {
            server.enqueue(sseToolCall("call_1", "mystery_tool", "{}"))
            server.enqueue(sseText("Recovered."))
            val texts = StringBuilder()
            engine.run(
                config = providerConfig(server),
                apiKey = "k",
                history = listOf(ChatMessage("user", "use mystery")),
                allowShell = false,
                onText = { texts.append(it) }
            )
            assertTrue(texts.toString().contains("Recovered."))
            val secondRequest = server.takeRequest().let { server.takeRequest() }.body.readUtf8()
            assertTrue(secondRequest.contains("Unknown tool: mystery_tool"))
        } finally {
            server.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `lets model finish after maximum tool calls`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val (engine, temp) = tempEngine()
        val limit = 3
        try {
            repeat(limit) { index ->
                server.enqueue(
                    sseToolCall("call_$index", "run_shell", "{\\\"command\\\":\\\"echo hi\\\"}")
                )
            }
            server.enqueue(sseText("Final summary."))
            val texts = StringBuilder()
            var toolCallCount = 0
            engine.run(
                config = providerConfig(server),
                apiKey = "k",
                history = listOf(ChatMessage("user", "loop")),
                allowShell = true,
                onText = { texts.append(it) },
                onToolCall = { toolCallCount = it },
                maxToolCalls = limit
            )
            assertTrue(texts.toString().contains("Final summary."))
            assertFalse(texts.toString().contains("[Stopped:"))
            assertTrue(toolCallCount == limit)
            var finalRequest = ""
            repeat(limit + 1) { finalRequest = server.takeRequest().body.readUtf8() }
            assertTrue(finalRequest.contains("Maximum of $limit tool calls reached"))
        } finally {
            server.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `MCP server failure does not break normal chat`() = runBlocking {
        val providerServer = MockWebServer()
        val mcpServer = MockWebServer()
        providerServer.start()
        mcpServer.start()
        val (engine, temp) = tempEngine()
        try {
            mcpServer.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
            providerServer.enqueue(sseText("Still works."))
            val texts = StringBuilder()
            engine.run(
                config = providerConfig(providerServer),
                apiKey = "k",
                history = listOf(ChatMessage("user", "hello")),
                allowShell = false,
                onText = { texts.append(it) },
                mcpServers = listOf(
                    McpServerConfig(
                        name = "Broken",
                        url = mcpServer.url("/mcp").toString(),
                        allowInsecureTls = true
                    )
                )
            )
            assertTrue(texts.toString().contains("Still works."))
        } finally {
            providerServer.shutdown()
            mcpServer.shutdown()
            temp.deleteRecursively()
        }
    }
}
