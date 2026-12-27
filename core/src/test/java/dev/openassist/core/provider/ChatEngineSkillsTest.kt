package dev.openassist.core.provider

import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.mcp.McpClient
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.SkillConfig
import dev.openassist.core.shell.ShellExecutor
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEngineSkillsTest {
    private fun sse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body)

    @Test
    fun `advertises enabled skills and returns instructions when invoked`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val temp = Files.createTempDirectory("openassist-skills-test").toFile()
        try {
            server.enqueue(
                sse(
                    """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"use_skill","arguments":"{\"name\":\"Pirate\"}"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

"""
                )
            )
            server.enqueue(
                sse("""data: {"choices":[{"delta":{"content":"Arrr, done."}}]}

data: [DONE]

""")
            )
            val engine = ChatEngine(
                ProviderClient(),
                ShellExecutor(File(temp, "conversation_workspaces")),
                mcp = McpClient()
            )
            val texts = StringBuilder()
            engine.run(
                config = ProviderConfig(
                    name = "test",
                    baseUrl = server.url("/v1").toString(),
                    model = "m",
                    allowInsecureTls = true
                ),
                apiKey = "k",
                history = listOf(ChatMessage("user", "talk like a pirate")),
                allowShell = false,
                onText = { texts.append(it) },
                skills = listOf(
                    SkillConfig(
                        name = "Pirate",
                        description = "Use when the user asks for pirate speak",
                        instructions = "Always answer like a friendly pirate."
                    ),
                    SkillConfig(
                        name = "Disabled Skill",
                        description = "Should not be offered",
                        instructions = "Never appear",
                        enabled = false
                    )
                )
            )
            assertTrue(texts.toString().contains("Arrr, done."))
            val firstRequest = server.takeRequest().body.readUtf8()
            assertTrue(firstRequest.contains("use_skill"))
            assertTrue(firstRequest.contains("Pirate"))
            assertTrue(firstRequest.contains("pirate speak"))
            assertFalse(firstRequest.contains("Disabled Skill"))
            val secondRequest = server.takeRequest().body.readUtf8()
            assertTrue(secondRequest.contains("\"role\":\"tool\""))
            assertTrue(secondRequest.contains("Always answer like a friendly pirate."))
        } finally {
            server.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `does not advertise use_skill when no skills are enabled`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val temp = Files.createTempDirectory("openassist-skills-none-test").toFile()
        try {
            server.enqueue(
                sse("""data: {"choices":[{"delta":{"content":"Hello."}}]}

data: [DONE]

""")
            )
            val engine = ChatEngine(
                ProviderClient(),
                ShellExecutor(File(temp, "conversation_workspaces")),
                mcp = McpClient()
            )
            engine.run(
                config = ProviderConfig(
                    name = "test",
                    baseUrl = server.url("/v1").toString(),
                    model = "m",
                    allowInsecureTls = true
                ),
                apiKey = "k",
                history = listOf(ChatMessage("user", "hi")),
                allowShell = false,
                onText = {},
                skills = listOf(
                    SkillConfig(name = "Off", instructions = "Disabled", enabled = false)
                )
            )
            val request = server.takeRequest().body.readUtf8()
            assertFalse(request.contains("use_skill"))
        } finally {
            server.shutdown()
            temp.deleteRecursively()
        }
    }
}
