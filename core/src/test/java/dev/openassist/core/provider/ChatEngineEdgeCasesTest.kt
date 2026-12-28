package dev.openassist.core.provider

import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.mcp.McpClient
import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.SkillConfig
import dev.openassist.core.shell.ShellExecutor
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ChatEngineEdgeCasesTest {
    private data class ToolCallSpec(val id: String, val name: String, val arguments: String)

    @Test
    fun `duplicate sanitized tool names get unique suffixes and route separately`() = runBlocking {
        val providerServer = MockWebServer()
        providerServer.start()
        val temp = Files.createTempDirectory("openassist-duplicate-tools").toFile()
        try {
            providerServer.enqueue(
                sseToolCalls(
                    ToolCallSpec("call_1", "mcp_my_server_echo", """{"value":"first"}"""),
                    ToolCallSpec("call_2", "mcp_my_server_echo_2", """{"value":"second"}""")
                )
            )
            providerServer.enqueue(sseText("Both routed."))
            val first = RecordingServer(id = "my server", name = "First")
            val second = RecordingServer(id = "my_server", name = "Second")
            val engine = engine(temp)
            val texts = StringBuilder()
            engine.run(
                config = providerConfig(providerServer),
                apiKey = "k",
                history = listOf(ChatMessage("user", "echo")),
                allowShell = false,
                onText = { texts.append(it) },
                inProcessServers = listOf(first, second)
            )

            assertTrue(texts.toString().contains("Both routed."))
            val firstRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(firstRequest.contains("mcp_my_server_echo"))
            assertTrue(firstRequest.contains("mcp_my_server_echo_2"))

            assertEquals(1, first.received.size)
            assertEquals(1, second.received.size)
            assertEquals("first", first.received.single()["value"]?.jsonPrimitive?.contentOrNull)
            assertEquals("second", second.received.single()["value"]?.jsonPrimitive?.contentOrNull)

            val secondRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(secondRequest.contains("first"))
            assertTrue(secondRequest.contains("second"))
        } finally {
            providerServer.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `calls to the same server run in order and preserve result order`() = runBlocking {
        val providerServer = MockWebServer()
        providerServer.start()
        val temp = Files.createTempDirectory("openassist-ordered-tools").toFile()
        try {
            providerServer.enqueue(
                sseToolCalls(
                    ToolCallSpec("call_1", "mcp_ordered_step", """{"n":1}"""),
                    ToolCallSpec("call_2", "mcp_ordered_step", """{"n":2}"""),
                    ToolCallSpec("call_3", "mcp_ordered_step", """{"n":3}""")
                )
            )
            providerServer.enqueue(sseText("Ordered done."))
            val server = OrderedServer()
            val engine = engine(temp)
            val counts = mutableListOf<Int>()
            val texts = StringBuilder()
            engine.run(
                config = providerConfig(providerServer),
                apiKey = "k",
                history = listOf(ChatMessage("user", "steps")),
                allowShell = false,
                onText = { texts.append(it) },
                onToolCall = { counts += it },
                inProcessServers = listOf(server)
            )

            assertTrue(texts.toString().contains("Ordered done."))
            assertEquals(listOf(1, 2, 3), counts)
            assertEquals(
                listOf("start-1", "end-1", "start-2", "end-2", "start-3", "end-3"),
                server.events
            )
            providerServer.takeRequest()
            val secondRequest = providerServer.takeRequest().body.readUtf8()
            val r1 = secondRequest.indexOf("result-1")
            val r2 = secondRequest.indexOf("result-2")
            val r3 = secondRequest.indexOf("result-3")
            assertTrue(r1 >= 0 && r2 > r1 && r3 > r2)
        } finally {
            providerServer.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `malformed in-process and shell arguments are handled without crashing`() = runBlocking {
        val providerServer = MockWebServer()
        providerServer.start()
        val temp = Files.createTempDirectory("openassist-malformed-args").toFile()
        try {
            providerServer.enqueue(
                sseToolCalls(
                    ToolCallSpec("call_1", "mcp_args_echo", "not-json"),
                    ToolCallSpec("call_2", "run_shell", "not-json")
                )
            )
            providerServer.enqueue(sseText("Recovered."))
            val argsServer = RecordingServer(id = "args", name = "Args")
            val engine = engine(temp)
            val texts = StringBuilder()
            engine.run(
                config = providerConfig(providerServer),
                apiKey = "k",
                history = listOf(ChatMessage("user", "bad args")),
                allowShell = true,
                onText = { texts.append(it) },
                inProcessServers = listOf(argsServer)
            )

            assertTrue(texts.toString().contains("Recovered."))
            assertEquals(1, argsServer.received.size)
            assertTrue(argsServer.received.single().isEmpty())
            providerServer.takeRequest()
            val secondRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(secondRequest.contains("Missing or invalid command argument"))
        } finally {
            providerServer.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `skill lookup is case insensitive and reports missing or malformed names`() = runBlocking {
        val providerServer = MockWebServer()
        providerServer.start()
        val temp = Files.createTempDirectory("openassist-skill-errors").toFile()
        try {
            providerServer.enqueue(
                sseToolCalls(
                    ToolCallSpec("call_1", "use_skill", """{"name":"PIRATE"}"""),
                    ToolCallSpec("call_2", "use_skill", "not-json"),
                    ToolCallSpec("call_3", "use_skill", """{"name":"Unknown"}""")
                )
            )
            providerServer.enqueue(sseText("Done."))
            val engine = engine(temp)
            val texts = StringBuilder()
            engine.run(
                config = providerConfig(providerServer),
                apiKey = "k",
                history = listOf(ChatMessage("user", "use skill")),
                allowShell = false,
                onText = { texts.append(it) },
                skills = listOf(
                    SkillConfig(
                        id = "s1",
                        name = "Pirate",
                        description = "Pirate speech",
                        instructions = "Speak like a pirate."
                    )
                )
            )

            assertTrue(texts.toString().contains("Done."))
            val firstRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(firstRequest.contains("use_skill"))
            val secondRequest = providerServer.takeRequest().body.readUtf8()
            assertTrue(secondRequest.contains("Speak like a pirate."))
            assertTrue(secondRequest.contains("Skill not found: (missing name)"))
            assertTrue(secondRequest.contains("Skill not found: Unknown"))
        } finally {
            providerServer.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `cancellation mid-tool propagates and cancels the tool call`() = runBlocking {
        val providerServer = MockWebServer()
        providerServer.start()
        val temp = Files.createTempDirectory("openassist-cancel-tool").toFile()
        try {
            providerServer.enqueue(
                sseToolCalls(ToolCallSpec("call_1", "mcp_hang_wait", "{}"))
            )
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val hangingServer = object : McpInProcessServer {
                override val id = "hang"
                override val name = "Hang"
                override val description = "test"
                override suspend fun listTools() = listOf(
                    McpTool("wait", "Wait", """{"type":"object","properties":{}}""")
                )

                override suspend fun callTool(toolName: String, arguments: JsonObject): String {
                    started.complete(Unit)
                    try {
                        CompletableDeferred<Unit>().await()
                    } finally {
                        cancelled.complete(Unit)
                    }
                    return "unreachable"
                }
            }
            val engine = engine(temp)
            val job = launch(Dispatchers.Default) {
                engine.run(
                    config = providerConfig(providerServer),
                    apiKey = "k",
                    history = listOf(ChatMessage("user", "wait forever")),
                    allowShell = false,
                    onText = {},
                    inProcessServers = listOf(hangingServer)
                )
            }
            withTimeout(3_000) { started.await() }
            job.cancelAndJoin()
            withTimeout(3_000) { cancelled.await() }
            assertTrue(job.isCancelled)
        } finally {
            providerServer.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `provider errors propagate without emitting partial callbacks`() = runBlocking {
        val providerServer = MockWebServer()
        providerServer.start()
        val temp = Files.createTempDirectory("openassist-provider-error").toFile()
        try {
            providerServer.enqueue(
                MockResponse()
                    .setResponseCode(500)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"message":"server exploded"}}""")
            )
            val engine = engine(temp)
            val texts = StringBuilder()
            try {
                engine.run(
                    config = providerConfig(providerServer),
                    apiKey = "k",
                    history = listOf(ChatMessage("user", "hi")),
                    allowShell = false,
                    onText = { texts.append(it) }
                )
                fail("Expected ProviderException")
            } catch (e: ProviderException) {
                assertEquals(ErrorKind.SERVER, e.kind)
                assertTrue(e.message.contains("500"))
            }
            assertEquals("", texts.toString())
        } finally {
            providerServer.shutdown()
            temp.deleteRecursively()
        }
    }

    private fun engine(temp: File) = ChatEngine(
        ProviderClient(),
        ShellExecutor(File(temp, "conversation_workspaces")),
        mcp = McpClient()
    )

    private fun providerConfig(server: MockWebServer) = ProviderConfig(
        name = "test",
        baseUrl = server.url("/v1").toString(),
        model = "m",
        allowInsecureTls = true
    )

    private fun sseToolCalls(vararg calls: ToolCallSpec): MockResponse {
        val payload = buildJsonObject {
            put("choices", buildJsonArray {
                add(buildJsonObject {
                    put("delta", buildJsonObject {
                        put("tool_calls", buildJsonArray {
                            calls.forEachIndexed { index, call ->
                                add(buildJsonObject {
                                    put("index", index)
                                    put("id", call.id)
                                    put("function", buildJsonObject {
                                        put("name", call.name)
                                        put("arguments", call.arguments)
                                    })
                                })
                            }
                        })
                    })
                    put("finish_reason", "tool_calls")
                })
            })
        }
        return MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream")
            .setBody("data: $payload\n\ndata: [DONE]\n\n")
    }

    private fun sseText(text: String): MockResponse {
        val payload = buildJsonObject {
            put("choices", buildJsonArray {
                add(buildJsonObject {
                    put("delta", buildJsonObject { put("content", text) })
                })
            })
        }
        return MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream")
            .setBody("data: $payload\n\ndata: [DONE]\n\n")
    }

    private class RecordingServer(
        override val id: String,
        override val name: String
    ) : McpInProcessServer {
        override val description: String = "test"
        val received = mutableListOf<JsonObject>()

        override suspend fun listTools(): List<McpTool> = listOf(
            McpTool("echo", "Echo", """{"type":"object","properties":{"value":{"type":"string"}}}""")
        )

        override suspend fun callTool(toolName: String, arguments: JsonObject): String {
            received += arguments
            return buildJsonObject {
                put("server", id)
                put("value", arguments["value"]?.jsonPrimitive?.contentOrNull ?: "empty")
            }.toString()
        }
    }

    private class OrderedServer : McpInProcessServer {
        override val id: String = "ordered"
        override val name: String = "Ordered"
        override val description: String = "test"
        val events = mutableListOf<String>()

        override suspend fun listTools(): List<McpTool> = listOf(
            McpTool("step", "Step", """{"type":"object","properties":{"n":{"type":"integer"}}}""")
        )

        override suspend fun callTool(toolName: String, arguments: JsonObject): String {
            val n = arguments["n"]?.jsonPrimitive?.contentOrNull ?: "?"
            events += "start-$n"
            delay(20)
            events += "end-$n"
            return """{"result":"result-$n"}"""
        }
    }
}
