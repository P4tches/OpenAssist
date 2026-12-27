package dev.openassist.core.provider

import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.shell.ShellExecutor
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEngineBuiltinTest {
    @Test
    fun `discovers and executes built-in in-process MCP tools`() = runBlocking {
        val providerServer = MockWebServer()
        providerServer.start()
        try {
            providerServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"mcp_alarms_timers_echo","arguments":"{\"text\":\"hi\"}"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

"""
                    )
            )
            providerServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        """data: {"choices":[{"delta":{"content":"Done builtin!"}}]}

data: [DONE]

"""
                    )
            )
            val fakeServer = object : McpInProcessServer {
                override val id = "alarms_timers"
                override val name = "Alarms & Timers"
                override val description = "test"
                override suspend fun listTools() = listOf(
                    McpTool(
                        name = "echo",
                        description = "Echo text",
                        inputSchemaJson = """{"type":"object","properties":{"text":{"type":"string"}}}"""
                    )
                )
                override suspend fun callTool(toolName: String, arguments: JsonObject): String {
                    assertEquals("echo", toolName)
                    return "builtin:" + arguments["text"]?.jsonPrimitive?.contentOrNull
                }
            }
            val config = ProviderConfig(
                name = "test",
                baseUrl = providerServer.url("/v1").toString(),
                model = "m",
                allowInsecureTls = true
            )
            val temp = Files.createTempDirectory("openassist-builtin-test").toFile()
            val engine = ChatEngine(ProviderClient(), ShellExecutor(File(temp, "conversation_workspaces")))
            val texts = StringBuilder()
            val toolCounts = mutableListOf<Int>()
            engine.run(
                config = config,
                apiKey = "k",
                history = listOf(ChatMessage("user", "set a timer")),
                allowShell = false,
                onText = { texts.append(it) },
                onToolCall = { toolCounts.add(it) },
                inProcessServers = listOf(fakeServer)
            )
            assertTrue(texts.toString().contains("Done builtin!"))
            assertEquals(1, toolCounts.last())
            val firstRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(firstRequest.contains("mcp_alarms_timers_echo"))
            assertTrue(firstRequest.contains("Built-in MCP server"))
            val secondRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(secondRequest.contains("builtin:hi"))
        } finally {
            providerServer.shutdown()
        }
    }
}
