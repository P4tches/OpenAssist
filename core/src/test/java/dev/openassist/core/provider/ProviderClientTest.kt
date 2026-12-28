package dev.openassist.core.provider

import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.ProviderType
import dev.openassist.core.model.ThinkingLevel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ProviderClientTest {
    private lateinit var server: MockWebServer
    private val client = ProviderClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `normalizes base url with and without v1`() {
        assertEquals("http://host:8080/v1", ProviderClient.normalizeBase("http://host:8080"))
        assertEquals("http://host:8080/v1", ProviderClient.normalizeBase("http://host:8080/"))
        assertEquals("http://host:8080/v1", ProviderClient.normalizeBase("http://host:8080/v1"))
        assertEquals("http://host/v1/chat/completions", ProviderClient.endpoint("http://host", "chat/completions"))
    }

    @Test
    fun `preserves explicit versioned and special provider paths`() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai",
            ProviderClient.normalizeBase("https://generativelanguage.googleapis.com/v1beta/openai/")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            ProviderClient.endpoint("https://generativelanguage.googleapis.com/v1beta/openai", "chat/completions")
        )
        assertEquals(
            "https://api.perplexity.ai",
            ProviderClient.normalizeBase("https://api.perplexity.ai/")
        )
        assertEquals(
            "https://api.perplexity.ai/chat/completions",
            ProviderClient.endpoint("https://api.perplexity.ai", "chat/completions")
        )
        assertEquals(
            "https://models.inference.ai.azure.com",
            ProviderClient.normalizeBase("https://models.inference.ai.azure.com")
        )
        assertEquals("https://host/v2", ProviderClient.normalizeBase("https://host/v2"))
    }

    @Test
    fun `reuses http clients with matching tls policy`() {
        val secureA = HttpClientFactory.buildForUrl("https://one.example/v1", allowInsecureTls = false)
        val secureB = HttpClientFactory.buildForUrl("https://two.example/v1", allowInsecureTls = false)
        val insecure = HttpClientFactory.buildForUrl("http://local.example/v1", allowInsecureTls = true)
        assertSame(secureA, secureB)
        assertNotSame(secureA, insecure)
    }

    @Test
    fun `does not follow redirects or forward credentials`() = runBlocking {
        val target = MockWebServer()
        target.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", target.url("/steal").toString())
            )
            val config = ProviderConfig(
                name = "redirect-test",
                baseUrl = server.url("/v1").toString(),
                model = "test-model",
                allowInsecureTls = true,
                headers = mapOf("X-Custom-Auth" to "custom-secret")
            )
            try {
                client.streamChat(config, "api-secret", listOf(ChatMessage("user", "hi"))).toList()
                fail("Expected redirect response to fail")
            } catch (_: ProviderException) {
                // Expected: 3xx is surfaced as an HTTP error, not followed.
            }
            assertEquals(0, target.requestCount)
            val recorded = server.takeRequest()
            assertEquals("custom-secret", recorded.getHeader("X-Custom-Auth"))
        } finally {
            target.shutdown()
        }
    }

    @Test
    fun `streams openai sse deltas`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\" world\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        val config = ProviderConfig(
            name = "test",
            baseUrl = server.url("/v1").toString(),
            model = "test-model",
            allowInsecureTls = true,
            systemPrompt = "Be brief"
        )
        val chunks = client.streamChat(config, "secret-key", listOf(ChatMessage("user", "hi"))).toList()
        assertEquals(listOf("Hello", " world"), chunks)
        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer secret-key", recorded.getHeader("Authorization"))
        val body = recorded.body.readUtf8()
        assertTrue(body.contains("\"model\":\"test-model\""))
        assertTrue(body.contains("\"stream\":true"))
        assertTrue(body.contains("\"content\":\"hi\""))
        assertTrue(body.contains("Be brief"))
        assertTrue(!body.contains("reasoning_effort"))
    }

    @Test
    fun `sends openai reasoning effort when thinking is enabled`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: [DONE]\n\n")
        )
        val config = ProviderConfig(
            name = "test",
            baseUrl = server.url("/v1").toString(),
            model = "reasoning-model",
            temperature = 0.3,
            thinkingLevel = ThinkingLevel.HIGH,
            allowInsecureTls = true
        )
        client.streamChat(config, "k", listOf(ChatMessage("user", "think"))).toList()
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"reasoning_effort\":\"high\""))
        assertTrue(body.contains("\"temperature\":1.0"))
    }

    @Test
    fun `streams anthropic sse deltas and headers`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: message_start\n" +
                        "data: {\"type\":\"message_start\"}\n\n" +
                        "event: content_block_delta\n" +
                        "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Hi \"}}\n\n" +
                        "event: content_block_delta\n" +
                        "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"there\"}}\n\n" +
                        "event: message_stop\n" +
                        "data: {\"type\":\"message_stop\"}\n\n"
                )
        )
        val config = ProviderConfig(
            name = "claude",
            type = ProviderType.ANTHROPIC,
            baseUrl = server.url("/").toString(),
            model = "claude-test",
            allowInsecureTls = true
        )
        val chunks = client.streamChat(config, "anthropic-key", listOf(ChatMessage("user", "hi"))).toList()
        assertEquals(listOf("Hi ", "there"), chunks)
        val recorded = server.takeRequest()
        assertEquals("/v1/messages", recorded.path)
        assertEquals("anthropic-key", recorded.getHeader("x-api-key"))
        assertEquals("2023-06-01", recorded.getHeader("anthropic-version"))
        val body = recorded.body.readUtf8()
        assertTrue(body.contains("\"max_tokens\":4096"))
        assertTrue(body.contains("\"stream\":true"))
        assertTrue(!body.contains("\"thinking\""))
    }

    @Test
    fun `sends anthropic thinking budget when thinking is enabled`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n")
        )
        val config = ProviderConfig(
            name = "claude",
            type = ProviderType.ANTHROPIC,
            baseUrl = server.url("/").toString(),
            model = "claude-test",
            temperature = 0.2,
            maxTokens = 1024,
            thinkingLevel = ThinkingLevel.MEDIUM,
            allowInsecureTls = true
        )
        client.streamChat(config, "key", listOf(ChatMessage("user", "think"))).toList()
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"thinking\":{\"type\":\"enabled\",\"budget_tokens\":4096}"))
        assertTrue(body.contains("\"max_tokens\":5120"))
        assertTrue(body.contains("\"temperature\":1.0"))
        assertTrue(!body.contains("reasoning_effort"))
    }

    @Test
    fun `merges extra body and supports non streaming`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"choices\":[{\"message\":{\"content\":\"full answer\"}}]}")
        )
        val config = ProviderConfig(
            name = "test",
            baseUrl = server.url("/v1").toString(),
            model = "m",
            stream = false,
            extraBody = "{\"top_p\":0.5,\"reasoning_effort\":\"low\"}",
            allowInsecureTls = true
        )
        val chunks = client.streamChat(config, "", listOf(ChatMessage("user", "hi"))).toList()
        assertEquals(listOf("full answer"), chunks)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"top_p\":0.5"))
        assertTrue(body.contains("\"reasoning_effort\":\"low\""))
    }

    @Test
    fun `maps http errors to provider kinds`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("{\"error\":{\"message\":\"bad key\"}}")
        )
        val config = ProviderConfig(
            name = "test",
            baseUrl = server.url("/v1").toString(),
            model = "m",
            allowInsecureTls = true
        )
        try {
            client.streamChat(config, "wrong", listOf(ChatMessage("user", "hi"))).toList()
            fail("Expected ProviderException")
        } catch (e: ProviderException) {
            assertEquals(ErrorKind.AUTH, e.kind)
            assertTrue(e.message.contains("bad key"))
        }
    }

    @Test
    fun `anthropic skips blank assistant and merges consecutive roles`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n")
        )
        val config = ProviderConfig(
            name = "claude",
            type = ProviderType.ANTHROPIC,
            baseUrl = server.url("/").toString(),
            model = "claude-test",
            allowInsecureTls = true
        )
        client.streamChat(
            config,
            "key",
            listOf(
                ChatMessage("user", "first question"),
                ChatMessage("assistant", ""),
                ChatMessage("user", "follow up")
            )
        ).toList()
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("first question"))
        assertTrue(body.contains("follow up"))
        assertTrue(!body.contains("\"content\":\"\""))
        // One merged user turn after the blank assistant placeholder was filtered.
        assertEquals(1, Regex("\"role\":\"user\"").findAll(body).count())
    }

    @Test
    fun `streams openai tool call deltas and advertises tools`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"run_shell","arguments":"{\"command\":\"echo"}}]}}]}

data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":" hi\"}"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

"""
                )
        )
        val config = ProviderConfig(
            name = "test",
            baseUrl = server.url("/v1").toString(),
            model = "m",
            allowInsecureTls = true
        )
        val tool = dev.openassist.core.model.ToolSpec(
            name = "run_shell",
            description = "run shell",
            parametersJson = """{"type":"object","properties":{"command":{"type":"string"}},"required":["command"]}"""
        )
        val events = client.streamTurn(config, "k", listOf(ChatMessage("user", "run it")), listOf(tool)).toList()
        val toolDeltas = events.filterIsInstance<StreamEvent.ToolCallDelta>()
        assertEquals("call_1", toolDeltas.first().id)
        assertEquals("run_shell", toolDeltas.first().name)
        assertTrue(toolDeltas.joinToString("") { it.argumentsDelta }.contains("echo"))
        assertEquals("tool_calls", events.filterIsInstance<StreamEvent.Finish>().last().reason)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"tools\""))
        assertTrue(body.contains("run_shell"))
    }

    @Test
    fun `streams anthropic tool use blocks`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """event: content_block_start
data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"run_shell","input":{}}}

event: content_block_delta
data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"command\":\"ls\"}"}}

event: message_delta
data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}

event: message_stop
data: {"type":"message_stop"}

"""
                )
        )
        val config = ProviderConfig(
            name = "claude",
            type = ProviderType.ANTHROPIC,
            baseUrl = server.url("/").toString(),
            model = "claude-test",
            allowInsecureTls = true
        )
        val tool = dev.openassist.core.model.ToolSpec(
            name = "run_shell",
            description = "run shell",
            parametersJson = """{"type":"object","properties":{"command":{"type":"string"}},"required":["command"]}"""
        )
        val events = client.streamTurn(
            config, "k", listOf(ChatMessage("user", "run it")), listOf(tool)
        ).toList()
        val toolDeltas = events.filterIsInstance<StreamEvent.ToolCallDelta>()
        assertEquals("toolu_1", toolDeltas.first().id)
        assertEquals("run_shell", toolDeltas.first().name)
        assertTrue(toolDeltas.joinToString("") { it.argumentsDelta }.contains("ls"))
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("run_shell"))
        assertTrue(body.contains("\"input_schema\""))
    }

    @Test
    fun `lists openai models`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"data\":[{\"id\":\"zeta\"},{\"id\":\"alpha\"}]}")
        )
        val config = ProviderConfig(
            name = "test",
            baseUrl = server.url("/v1").toString(),
            model = "m",
            allowInsecureTls = true
        )
        val models = client.listModels(config, "k")
        assertEquals(listOf("alpha", "zeta"), models)
        assertEquals("/v1/models", server.takeRequest().path)
    }
}
