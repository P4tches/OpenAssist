package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `supports tools pagination resources prompts completion logging and ping`() = runBlocking {
        val server = MockWebServer()
        val methods = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                val obj = json.parseToJsonElement(body).jsonObject
                val method = obj["method"]?.jsonPrimitive?.contentOrNull
                val id = obj["id"]?.jsonPrimitive?.intOrNull
                if (method != null) methods += method
                if (id == null) return MockResponse().setResponseCode(202)
                val params = obj["params"]?.jsonObject
                val result = when (method) {
                    "initialize" -> """{"protocolVersion":"2025-11-25","capabilities":{"tools":{},"resources":{},"prompts":{},"completions":{},"logging":{}},"serverInfo":{"name":"full-server","version":"2.0"},"instructions":"Be nice"}"""
                    "tools/list" -> if (params?.get("cursor") == null) {
                        """{"tools":[{"name":"a","description":"Tool A","inputSchema":{"type":"object"}}],"nextCursor":"page2"}"""
                    } else {
                        """{"tools":[{"name":"b","title":"Tool B","description":"Tool B desc","inputSchema":{"type":"object"}}]}"""
                    }
                    "resources/list" -> """{"resources":[{"uri":"file:///doc.txt","name":"doc.txt","mimeType":"text/plain"}]}"""
                    "resources/templates/list" -> """{"resourceTemplates":[{"uriTemplate":"file:///{path}","name":"files"}]}"""
                    "resources/read" -> """{"contents":[{"uri":"file:///doc.txt","mimeType":"text/plain","text":"hello resource"}]}"""
                    "prompts/list" -> """{"prompts":[{"name":"review","description":"Review code","arguments":[{"name":"code","required":true}]}]}"""
                    "prompts/get" -> """{"description":"Code review","messages":[{"role":"user","content":{"type":"text","text":"prompt text"}}]}"""
                    "completion/complete" -> """{"completion":{"values":["alpha","alpine"],"total":2,"hasMore":false}}"""
                    "logging/setLevel" -> "{}"
                    "ping" -> "{}"
                    else -> return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                        .setBody("""{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"Method not found"}}""")
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
            }
        }
        server.start()
        try {
            val config = McpServerConfig(
                id = "full",
                name = "Full",
                url = server.url("/mcp").toString(),
                allowInsecureTls = true
            )
            val client = McpClient()
            val tools = client.listTools(config)
            assertEquals(listOf("a", "b"), tools.map { it.name })
            assertEquals("Tool B", tools[1].title)
            val resources = client.listResources(config)
            assertEquals("file:///doc.txt", resources.single().uri)
            val templates = client.listResourceTemplates(config)
            assertEquals("file:///{path}", templates.single().uriTemplate)
            assertEquals("hello resource", client.readResource(config, "file:///doc.txt"))
            val prompts = client.listPrompts(config)
            assertEquals("review", prompts.single().name)
            assertTrue(prompts.single().arguments.single().required)
            assertEquals(
                "Code review\n\nuser: prompt text",
                client.getPrompt(config, "review", mapOf("code" to "x"))
            )
            val completions = client.complete(
                config,
                kotlinx.serialization.json.buildJsonObject {
                    put("type", kotlinx.serialization.json.JsonPrimitive("ref/prompt"))
                    put("name", kotlinx.serialization.json.JsonPrimitive("review"))
                },
                "language",
                "al"
            )
            assertEquals(listOf("alpha", "alpine"), completions)
            client.setLoggingLevel(config, "info")
            client.ping(config)
            val details = client.describeServer(config)
            assertEquals("full-server", details.serverName)
            assertEquals("2025-11-25", details.protocolVersion)
            assertEquals("Be nice", details.instructions)
            assertEquals(2, details.tools.size)
            assertEquals(1, details.resources.size)
            assertEquals(1, details.prompts.size)
            assertTrue(methods.contains("notifications/initialized"))
            assertTrue(methods.contains("ping"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `reinitializes session after server returns 404`() = runBlocking {
        val server = MockWebServer()
        var initializeCount = 0
        var resourcesCalls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val obj = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val method = obj["method"]?.jsonPrimitive?.contentOrNull
                val id = obj["id"]?.jsonPrimitive?.intOrNull
                if (id == null) return MockResponse().setResponseCode(202)
                return when (method) {
                    "initialize" -> {
                        initializeCount++
                        MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setHeader("Mcp-Session-Id", "s$initializeCount")
                            .setBody(
                                """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-11-25","capabilities":{"tools":{},"resources":{}}}}"""
                            )
                    }
                    "tools/list" -> MockResponse().setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"tools":[]}}""")
                    "resources/list" -> {
                        resourcesCalls++
                        if (resourcesCalls == 1) {
                            MockResponse().setResponseCode(404)
                        } else {
                            MockResponse().setResponseCode(200)
                                .setHeader("Content-Type", "application/json")
                                .setBody(
                                    """{"jsonrpc":"2.0","id":$id,"result":{"resources":[{"uri":"x","name":"x"}]}}"""
                                )
                        }
                    }
                    else -> MockResponse().setResponseCode(202)
                }
            }
        }
        server.start()
        try {
            val config = McpServerConfig(
                id = "reinit",
                name = "Reinit",
                url = server.url("/mcp").toString(),
                allowInsecureTls = true
            )
            val client = McpClient()
            client.listTools(config)
            val resources = client.listResources(config)
            assertEquals("x", resources.single().uri)
            assertEquals(2, initializeCount)
        } finally {
            server.shutdown()
        }
    }
}
