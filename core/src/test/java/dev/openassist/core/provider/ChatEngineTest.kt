package dev.openassist.core.provider

import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.shell.ShellExecutor
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEngineTest {
    @Test
    fun `runs shell tool and feeds result back to model`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"run_shell","arguments":"{\"command\":\"echo hello\"}"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

"""
                    )
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody("""data: {"choices":[{"delta":{"content":"Done!"}}]}

data: [DONE]

""")
            )
            val config = ProviderConfig(
                name = "test",
                baseUrl = server.url("/v1").toString(),
                model = "m",
                allowInsecureTls = true
            )
            val temp = Files.createTempDirectory("openassist-test").toFile()
            val engine = ChatEngine(ProviderClient(), ShellExecutor(File(temp, "conversation_workspaces")))
            val texts = StringBuilder()
            val toolCounts = mutableListOf<Int>()
            engine.run(
                config = config,
                apiKey = "k",
                history = listOf(ChatMessage("user", "run echo")),
                allowShell = true,
                onText = { texts.append(it) },
                onToolCall = { toolCounts.add(it) }
            )
            assertTrue(texts.toString().contains("Done!"))
            assertTrue(toolCounts.last() == 1)
            val firstRequest = server.takeRequest().body.readUtf8()
            assertTrue(firstRequest.contains("run_shell"))
            val systemContent = Json.parseToJsonElement(firstRequest)
                .jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
            assertTrue(systemContent == ProviderConfig.DEFAULT_SYSTEM_PROMPT)
            assertFalse(systemContent.contains("You have a run_shell tool"))
            assertFalse(systemContent.contains("Keep replies brief and conversational"))
            val secondRequest = server.takeRequest().body.readUtf8()
            assertTrue(secondRequest.contains("\"role\":\"tool\""))
            assertTrue(secondRequest.contains("\"tool_call_id\":\"call_1\""))
            assertTrue(secondRequest.contains("hello"))
        } finally {
            server.shutdown()
        }
    }
}
