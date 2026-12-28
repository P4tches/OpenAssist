package dev.openassist.core.device

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchMcpServerTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val emptyArgs = JsonObject(emptyMap())

    @Test
    fun `parses Bing RSS results and limits count`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val rss = """<?xml version="1.0"?><rss><channel>
                <item><title>Pasta &amp; Sauce</title><link>https://example.com/pasta</link><description>Best &lt;pasta&gt; recipes</description></item>
                <item><title>Second</title><link>https://example.com/second</link><description>Second result</description></item>
                <item><title>Third</title><link>https://example.com/third</link><description>Third result</description></item>
            </channel></rss>"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(rss))
            val search = WebSearchMcpServer(server.url("/search").toString(), allowLocalNetwork = true)
            assertEquals(listOf("web_search", "fetch_page"), search.listTools().map { it.name })
            val result = json.parseToJsonElement(
                search.callTool(
                    "web_search",
                    buildJsonObject {
                        put("query", "pasta")
                        put("count", 2)
                    }
                )
            ).jsonObject
            assertTrue(result["ok"]?.jsonPrimitive?.booleanOrNull ?: false)
            val results = result["results"]!!.jsonArray
            assertEquals(2, results.size)
            val first = results[0].jsonObject
            assertEquals("Pasta & Sauce", first["title"]?.jsonPrimitive?.contentOrNull)
            assertEquals("https://example.com/pasta", first["url"]?.jsonPrimitive?.contentOrNull)
            assertEquals("Best <pasta> recipes", first["snippet"]?.jsonPrimitive?.contentOrNull)
            val request = server.takeRequest()
            assertEquals("pasta", request.requestUrl!!.queryParameter("q"))
            assertEquals("rss", request.requestUrl!!.queryParameter("format"))
            assertTrue(request.getHeader("User-Agent")!!.contains("Mozilla/5.0"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `fetches a page and converts html to markdown`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val html = """<!doctype html><html><head><title>Pasta Guide</title>
                <script>alert('no')</script><style>.x{}</style></head><body>
                <nav>Navigation junk</nav>
                <article>
                  <h1>Pasta Guide</h1>
                  <p>Try <strong>fresh</strong> pasta with <a href="/sauce">sauce</a>.</p>
                  <ul><li>Boil water</li><li>Add salt</li></ul>
                  <pre><code>echo pasta</code></pre>
                </article>
                <footer>Footer junk</footer>
                </body></html>"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(html))
            val search = WebSearchMcpServer(server.url("/search").toString(), allowLocalNetwork = true)
            val result = json.parseToJsonElement(
                search.callTool(
                    "fetch_page",
                    buildJsonObject { put("url", server.url("/guide").toString()) }
                )
            ).jsonObject
            assertTrue(result["ok"]?.jsonPrimitive?.booleanOrNull ?: false)
            assertEquals("Pasta Guide", result["title"]?.jsonPrimitive?.contentOrNull)
            assertEquals(server.url("/guide").toString(), result["final_url"]?.jsonPrimitive?.contentOrNull)
            val markdown = result["markdown"]?.jsonPrimitive?.contentOrNull.orEmpty()
            assertTrue(markdown.contains("# Pasta Guide"))
            assertTrue(markdown.contains("**fresh**"))
            assertTrue(markdown.contains("[sauce](" + server.url("/sauce") + ")"))
            assertTrue(markdown.contains("- Boil water"))
            assertTrue(markdown.contains("```"))
            assertTrue(!markdown.contains("Navigation junk"))
            assertTrue(!markdown.contains("Footer junk"))
            assertTrue(!markdown.contains("alert"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `truncates fetch_page output and validates urls`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val long = "<html><body><p>" + "word ".repeat(500) + "</p></body></html>"
            server.enqueue(MockResponse().setResponseCode(200).setBody(long))
            val search = WebSearchMcpServer(server.url("/search").toString(), allowLocalNetwork = true)
            val result = json.parseToJsonElement(
                search.callTool(
                    "fetch_page",
                    buildJsonObject {
                        put("url", server.url("/long").toString())
                        put("max_chars", 500)
                    }
                )
            ).jsonObject
            assertTrue(result["truncated"]?.jsonPrimitive?.booleanOrNull ?: false)
            assertTrue(result["markdown"]?.jsonPrimitive?.contentOrNull.orEmpty().endsWith("[truncated]"))

            val invalid = json.parseToJsonElement(
                search.callTool("fetch_page", buildJsonObject { put("url", "file:///etc/passwd") })
            ).jsonObject
            assertTrue(
                invalid["error"]?.jsonPrimitive?.contentOrNull
                    ?.contains("http:// or https://") == true
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `reports errors for blank query and HTTP failures`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val search = WebSearchMcpServer(server.url("/search").toString(), allowLocalNetwork = true)
            val blank = json.parseToJsonElement(
                search.callTool("web_search", buildJsonObject { put("query", "  ") })
            ).jsonObject
            assertTrue(blank["error"]?.jsonPrimitive?.contentOrNull?.contains("query is required") == true)

            server.enqueue(MockResponse().setResponseCode(500))
            val failed = json.parseToJsonElement(
                search.callTool(
                    "web_search",
                    buildJsonObject { put("query", "pasta") }
                )
            ).jsonObject
            assertTrue(failed["error"]?.jsonPrimitive?.contentOrNull?.contains("Search failed") == true)

            val unknown = json.parseToJsonElement(
                search.callTool("nope", emptyArgs)
            ).jsonObject
            assertTrue(unknown["error"]?.jsonPrimitive?.contentOrNull?.contains("Unknown web search tool") == true)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `blocks loopback private and special-use addresses`() {
        val blocked = listOf(
            "0.0.0.0",
            "127.0.0.1",
            "10.1.2.3",
            "172.16.0.1",
            "192.0.0.1",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "198.18.0.1",
            "224.0.0.1",
            "255.255.255.255",
            "::1",
            "fc00::1",
            "fe80::1",
            "::ffff:127.0.0.1"
        )
        for (raw in blocked) {
            assertTrue(
                "Expected $raw to be blocked",
                WebSearchMcpServer.isBlockedAddress(java.net.InetAddress.getByName(raw))
            )
        }
        assertFalse(WebSearchMcpServer.isBlockedAddress(java.net.InetAddress.getByName("93.184.216.34")))
    }

    @Test
    fun `blocks loopback and private-network fetches by default`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val search = WebSearchMcpServer(server.url("/search").toString())
            val result = json.parseToJsonElement(
                search.callTool(
                    "fetch_page",
                    buildJsonObject { put("url", server.url("/secret").toString()) }
                )
            ).jsonObject
            assertTrue(
                result["error"]?.jsonPrimitive?.contentOrNull
                    ?.contains("local or private-network") == true
            )
        } finally {
            server.shutdown()
        }
    }
}
