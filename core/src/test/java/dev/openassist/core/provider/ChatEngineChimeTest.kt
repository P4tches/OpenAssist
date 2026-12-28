package dev.openassist.core.provider

import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.shell.ShellExecutor
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEngineChimeTest {
    private fun sse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body)

    private fun config(server: MockWebServer) = ProviderConfig(
        name = "test",
        baseUrl = server.url("/v1").toString(),
        model = "m",
        allowInsecureTls = true
    )

    private fun advertisedToolNames(requestBody: String): List<String> {
        val tools = Json.parseToJsonElement(requestBody).jsonObject["tools"] as? JsonArray
            ?: return emptyList()
        return tools.mapNotNull { element ->
            element.jsonObject["function"]?.jsonObject?.get("name")
                ?.jsonPrimitive?.contentOrNull
        }
    }

    @Test
    fun `model can acknowledge a request with a chime and end the turn`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val temp = Files.createTempDirectory("openassist-chime-test").toFile()
        try {
            server.enqueue(
                sse(
                    """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_chime","function":{"name":"acknowledge_request","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

"""
                )
            )
            val engine = ChatEngine(
                ProviderClient(),
                ShellExecutor(File(temp, "conversation_workspaces"))
            )
            var chimeCount = 0
            val texts = StringBuilder()
            val result = engine.run(
                config = config(server),
                apiKey = "k",
                history = listOf(ChatMessage("user", "turn on the kitchen light")),
                allowShell = false,
                onText = { texts.append(it) },
                allowChimeAcknowledgement = true,
                onChimeAcknowledgement = { chimeCount++ }
            )
            assertEquals("", result)
            assertEquals("", texts.toString())
            assertEquals(1, chimeCount)
            val request = server.takeRequest().body.readUtf8()
            val toolNames = advertisedToolNames(request)
            assertTrue("acknowledge_request" in toolNames)
            assertFalse("run_shell" in toolNames)
            // No second provider call should be attempted after a chime acknowledgement.
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
            temp.deleteRecursively()
        }
    }

    @Test
    fun `chime tool is not advertised when disabled`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val temp = Files.createTempDirectory("openassist-chime-off-test").toFile()
        try {
            server.enqueue(
                sse("""data: {"choices":[{"delta":{"content":"Done."}}]}

data: [DONE]

""")
            )
            val engine = ChatEngine(
                ProviderClient(),
                ShellExecutor(File(temp, "conversation_workspaces"))
            )
            var chimeCount = 0
            engine.run(
                config = config(server),
                apiKey = "k",
                history = listOf(ChatMessage("user", "turn on the light")),
                allowShell = false,
                onText = {},
                allowChimeAcknowledgement = false,
                onChimeAcknowledgement = { chimeCount++ }
            )
            assertEquals(0, chimeCount)
            val request = server.takeRequest().body.readUtf8()
            assertFalse("acknowledge_request" in advertisedToolNames(request))
        } finally {
            server.shutdown()
            temp.deleteRecursively()
        }
    }
}
