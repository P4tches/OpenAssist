package dev.openassist.data

import dev.openassist.core.data.OpenAssistRepository
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.SkillConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class OpenAssistRepositoryTest {
    @Test
    fun `runChat filters built-ins and passes enabled skills`() = runBlocking {
        val repo = OpenAssistRepository(RuntimeEnvironment.getApplication())
        resetSettings(repo)
        try {
            repo.settings.setMathMcpEnabled(true)
            repo.settings.setMathMcpDisabledTools(listOf("calculate"))
            repo.settings.saveSkill(
                SkillConfig(
                    id = "skill-pirate",
                    name = "Pirate",
                    description = "Pirate speech",
                    instructions = "Speak like a pirate.",
                    enabled = true
                )
            )
            val provider = MockWebServer()
            provider.start()
            try {
                provider.enqueue(
                    sseToolCalls(
                        "call_1" to ("use_skill" to """{"name":"Pirate"}""")
                    )
                )
                provider.enqueue(sseText("Done."))
                val texts = StringBuilder()
                val counts = mutableListOf<Int>()
                val result = repo.runChat(
                    config = providerConfig(provider),
                    messages = listOf(ChatMessage("user", "use the pirate skill")),
                    allowShell = false,
                    onText = { texts.append(it) },
                    onToolCall = { counts += it }
                )

                assertTrue(result.contains("Done."))
                assertEquals(listOf(1), counts)
                val firstRequest = provider.takeRequest().body.readUtf8()
                val firstTools = advertisedToolNames(firstRequest)
                assertTrue("use_skill" in firstTools)
                assertTrue(firstRequest.contains("Pirate"))
                assertFalse("mcp_math_calculate" in firstTools)
                assertFalse("mcp_context_get_current_date" in firstTools)
                assertFalse("run_shell" in firstTools)
                assertFalse("acknowledge_request" in firstTools)
                val secondRequest = provider.takeRequest().body.readUtf8()
                assertTrue(secondRequest.contains("Speak like a pirate."))
            } finally {
                provider.shutdown()
            }
        } finally {
            resetSettings(repo)
        }
    }

    @Test
    fun `runChat passes shell and enabled MCP servers while hiding disabled ones`() = runBlocking {
        val repo = OpenAssistRepository(RuntimeEnvironment.getApplication())
        val provider = MockWebServer()
        val mcpEnabled = MockWebServer()
        val mcpDisabled = MockWebServer()
        resetSettings(repo)
        provider.start()
        mcpEnabled.start()
        mcpDisabled.start()
        try {
            repo.settings.setChimeReplies(true)
            repo.settings.saveMcpServer(
                McpServerConfig(
                    id = "mcp-demo",
                    name = "Demo",
                    url = mcpEnabled.url("/mcp").toString(),
                    allowInsecureTls = true
                )
            )
            repo.settings.saveMcpServer(
                McpServerConfig(
                    id = "mcp-off",
                    name = "Off",
                    url = mcpDisabled.url("/mcp").toString(),
                    allowInsecureTls = true,
                    enabled = false
                )
            )
            mcpEnabled.enqueue(
                jsonRpc(
                    id = 1,
                    result = """{"protocolVersion":"2025-11-25","capabilities":{"tools":{}},"serverInfo":{"name":"demo","version":"1"}}""",
                    session = "sess-demo"
                )
            )
            mcpEnabled.enqueue(MockResponse().setResponseCode(202))
            mcpEnabled.enqueue(
                jsonRpc(
                    id = 2,
                    result = """{"tools":[{"name":"echo","description":"Echo","inputSchema":{"type":"object"}}]}"""
                )
            )
            provider.enqueue(sseText("All wired."))

            val texts = StringBuilder()
            val result = repo.runChat(
                config = providerConfig(provider),
                messages = listOf(ChatMessage("user", "hello")),
                allowShell = true,
                onText = { texts.append(it) }
            )

            assertTrue(result.contains("All wired."))
            assertTrue(texts.toString().contains("All wired."))
            val request = provider.takeRequest().body.readUtf8()
            val tools = advertisedToolNames(request)
            assertTrue("run_shell" in tools)
            assertTrue("acknowledge_request" in tools)
            assertTrue("mcp_Demo_echo" in tools)
            assertFalse("mcp_Off_echo" in tools)
            assertEquals(3, mcpEnabled.requestCount)
            assertEquals(0, mcpDisabled.requestCount)
        } finally {
            provider.shutdown()
            mcpEnabled.shutdown()
            mcpDisabled.shutdown()
            resetSettings(repo)
        }
    }

    @Test
    fun `runChat forwards chime acknowledgement callback from settings`() = runBlocking {
        val repo = OpenAssistRepository(RuntimeEnvironment.getApplication())
        val provider = MockWebServer()
        resetSettings(repo)
        provider.start()
        try {
            repo.settings.setChimeReplies(true)
            provider.enqueue(
                sseToolCalls(
                    "call_chime" to ("acknowledge_request" to "{}")
                )
            )
            var chimes = 0
            val result = repo.runChat(
                config = providerConfig(provider),
                messages = listOf(ChatMessage("user", "turn on the light")),
                allowShell = false,
                onText = {},
                onChimeAcknowledgement = { chimes++ }
            )

            assertEquals("", result)
            assertEquals(1, chimes)
            assertEquals(1, provider.requestCount)
            val request = provider.takeRequest().body.readUtf8()
            assertTrue("acknowledge_request" in advertisedToolNames(request))
        } finally {
            provider.shutdown()
            resetSettings(repo)
        }
    }

    private suspend fun resetSettings(repo: OpenAssistRepository) {
        repo.settings.setAlarmsTimersMcpEnabled(false)
        repo.settings.setMathMcpEnabled(false)
        repo.settings.setContextMcpEnabled(false)
        repo.settings.setDeviceControlsMcpEnabled(false)
        repo.settings.setLocationMcpEnabled(false)
        repo.settings.setAppIntentsMcpEnabled(false)
        repo.settings.setWebSearchMcpEnabled(false)
        repo.settings.setChimeReplies(false)
        repo.settings.setAlarmsTimersMcpDisabledTools(emptyList())
        repo.settings.setMathMcpDisabledTools(emptyList())
        repo.settings.setContextMcpDisabledTools(emptyList())
        repo.settings.setDeviceControlsMcpDisabledTools(emptyList())
        repo.settings.setLocationMcpDisabledTools(emptyList())
        repo.settings.setAppIntentsMcpDisabledTools(emptyList())
        repo.settings.setWebSearchMcpDisabledTools(emptyList())
        repo.settings.skills.first().forEach { repo.settings.deleteSkill(it.id) }
        repo.settings.mcpServers.first().forEach { repo.settings.deleteMcpServer(it.id) }
    }

    private fun advertisedToolNames(requestBody: String): List<String> {
        val tools = Json.parseToJsonElement(requestBody).jsonObject["tools"] as? JsonArray
            ?: return emptyList()
        return tools.mapNotNull { element ->
            element.jsonObject["function"]?.jsonObject?.get("name")
                ?.jsonPrimitive?.contentOrNull
        }
    }

    private fun providerConfig(server: MockWebServer): ProviderConfig = ProviderConfig(
        id = "test-profile",
        name = "test",
        baseUrl = server.url("/v1").toString(),
        model = "m",
        allowInsecureTls = true
    )

    private fun sseToolCalls(vararg calls: Pair<String, Pair<String, String>>): MockResponse {
        val payload = buildJsonObject {
            put("choices", buildJsonArray {
                add(buildJsonObject {
                    put("delta", buildJsonObject {
                        put("tool_calls", buildJsonArray {
                            calls.forEachIndexed { index, (id, function) ->
                                add(buildJsonObject {
                                    put("index", index)
                                    put("id", id)
                                    put("function", buildJsonObject {
                                        put("name", function.first)
                                        put("arguments", function.second)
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

    private fun jsonRpc(id: Int, result: String, session: String? = null): MockResponse {
        val response = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
        if (session != null) response.setHeader("Mcp-Session-Id", session)
        return response
    }
}
