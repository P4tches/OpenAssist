package dev.openassist.core.device

import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** Built-in web search and page-to-Markdown fetcher using Bing RSS. */
class WebSearchMcpServer(
    private val endpoint: String = DEFAULT_ENDPOINT,
    client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
    private val allowLocalNetwork: Boolean = false
) : McpInProcessServer {
    private val client: OkHttpClient = if (allowLocalNetwork) {
        client
    } else {
        // Validate the exact addresses OkHttp will connect to. Checking with a
        // separate InetAddress lookup in an interceptor was vulnerable to DNS
        // rebinding and failed open when resolution threw.
        client.newBuilder()
            .dns(PublicOnlyDns)
            .build()
    }

    override val id: String = "web_search"
    override val name: String = "Web Search"
    override val description: String =
        "Built-in web search using Bing RSS plus a page fetcher that converts HTML to Markdown. Requires internet."

    override suspend fun listTools(): List<McpTool> = listOf(
        McpTool(
            name = "web_search",
            title = "Web search",
            description = "Search the web via Bing RSS and return titles, URLs, and snippets. " +
                "Use this for current, recent, or potentially outdated information, including releases, availability, prices, schedules, events, and anything that may have changed after your training cutoff, even if you think you already know the answer. " +
                "Use only these results; do not invent facts or links. If results are insufficient, use fetch_page on a result URL.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "query": {"type": "string", "description": "Search query"},
                    "count": {
                      "type": "integer",
                      "minimum": 1,
                      "maximum": 10,
                      "description": "Maximum number of results (default 5)"
                    }
                  },
                  "required": ["query"]
                }
            """.trimIndent()
        ),
        McpTool(
            name = "fetch_page",
            title = "Fetch page",
            description = "Fetch an HTTP/HTTPS page and convert its main content to Markdown. " +
                "Use this when search snippets are not enough. Returns title, final URL, and Markdown text.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "url": {"type": "string", "description": "HTTP or HTTPS URL to fetch"},
                    "max_chars": {
                      "type": "integer",
                      "minimum": 500,
                      "maximum": 30000,
                      "description": "Maximum Markdown characters to return (default 12000)"
                    }
                  },
                  "required": ["url"]
                }
            """.trimIndent()
        )
    )

    override suspend fun callTool(toolName: String, arguments: JsonObject): String =
        when (toolName) {
            "web_search" -> webSearch(arguments)
            "fetch_page" -> fetchPage(arguments)
            else -> errorJson("Unknown web search tool: $toolName")
        }

    private suspend fun webSearch(arguments: JsonObject): String {
        val query = arguments["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (query.isBlank()) return errorJson("query is required")
        val count = (arguments["count"]?.jsonPrimitive?.intOrNull ?: DEFAULT_COUNT)
            .coerceIn(1, MAX_COUNT)
        val results = try {
            search(query, count)
        } catch (e: Exception) {
            return errorJson("Search failed: ${e.message ?: "network error"}")
        }
        return buildJsonObject {
            put("ok", true)
            put("query", query)
            put("results", buildJsonArray {
                results.forEach { result ->
                    add(buildJsonObject {
                        put("title", result.title)
                        put("url", result.url)
                        put("snippet", result.snippet)
                    })
                }
            })
            put("message", if (results.isEmpty()) "No results found" else "${results.size} result(s)")
        }.toString()
    }

    private suspend fun fetchPage(arguments: JsonObject): String {
        val rawUrl = arguments["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (rawUrl.isBlank()) return errorJson("url is required")
        val parsed = rawUrl.toHttpUrlOrNull()
        if (parsed == null || (parsed.scheme != "http" && parsed.scheme != "https")) {
            return errorJson("url must be an http:// or https:// URL")
        }
        val maxChars = (arguments["max_chars"]?.jsonPrimitive?.intOrNull ?: DEFAULT_FETCH_CHARS)
            .coerceIn(MIN_FETCH_CHARS, MAX_FETCH_CHARS)
        val page = try {
            fetch(parsed.toString())
        } catch (e: Exception) {
            return errorJson("Fetch failed: ${e.message ?: "network error"}")
        }
        val converted = try {
            htmlToMarkdown(page.body, page.finalUrl)
        } catch (e: Exception) {
            return errorJson("Could not convert page: ${e.message ?: "parse error"}")
        }
        val truncated = converted.markdown.length > maxChars
        val markdown = if (truncated) {
            converted.markdown.take(maxChars).trimEnd() + "\n\n[truncated]"
        } else {
            converted.markdown
        }
        return buildJsonObject {
            put("ok", true)
            put("url", rawUrl)
            put("final_url", page.finalUrl)
            put("title", converted.title)
            put("markdown", markdown)
            put("characters", markdown.length)
            put("truncated", truncated)
        }.toString()
    }

    private suspend fun search(query: String, count: Int): List<SearchResult> =
        withContext(Dispatchers.IO) {
            val url = endpoint.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("format", "rss")
                .addQueryParameter("setlang", "en")
                .build()
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Accept", "application/rss+xml, application/xml;q=0.9, */*;q=0.8")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}")
                }
                parseBingRss(body).take(count)
            }
        }

    private suspend fun fetch(url: String): FetchedPage = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Accept", "text/html, application/xhtml+xml, text/plain;q=0.9, */*;q=0.8")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            val body = readLimited(response.body?.byteStream(), MAX_RESPONSE_BYTES)
            FetchedPage(
                finalUrl = response.request.url.toString(),
                contentType = contentType,
                body = body
            )
        }
    }

    private fun readLimited(stream: java.io.InputStream?, maxBytes: Int): String {
        if (stream == null) return ""
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buffer, 0, minOf(buffer.size, maxBytes - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun htmlToMarkdown(html: String, baseUrl: String): ConvertedPage {
        if (html.isBlank()) return ConvertedPage("", "")
        val doc = Jsoup.parse(html, baseUrl)
        val title = doc.title().trim()
        doc.select(
            "script, style, noscript, iframe, svg, canvas, form, button, nav, footer, header, aside"
        ).remove()
        val root = doc.selectFirst("article")
            ?: doc.selectFirst("main")
            ?: doc.body()
            ?: doc
        val markdown = renderNode(root, baseUrl)
            .replace(Regex("[ \\t]+\\n"), "\n")
            .replace(Regex("\\n[ \\t]+"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        return ConvertedPage(title, markdown)
    }

    private fun renderNode(node: Node, baseUrl: String): String {
        return when (node) {
            is TextNode -> node.text()
            is Element -> renderElement(node, baseUrl)
            else -> ""
        }
    }

    private fun renderElement(element: Element, baseUrl: String): String {
        val tag = element.normalName().lowercase()
        val children = element.childNodes().joinToString("") { renderNode(it, baseUrl) }
        return when (tag) {
            "br" -> "\n"
            "hr" -> "\n---\n\n"
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val level = tag.substring(1).toIntOrNull() ?: 1
                "\n\n" + "#".repeat(level.coerceIn(1, 6)) + " " +
                    children.trim().replace(Regex("\\s+"), " ") + "\n\n"
            }
            "p" -> "\n\n" + children.trim() + "\n\n"
            "strong", "b" -> "**${children.trim()}**"
            "em", "i" -> "*${children.trim()}*"
            "code" -> "`${element.wholeText().trim()}`"
            "pre" -> "\n\n```\n" + element.wholeText().trimEnd() + "\n```\n\n"
            "blockquote" -> "\n\n" + children.trim().lines().joinToString("\n") { "> $it" } + "\n\n"
            "ul", "ol" -> renderList(element, baseUrl, ordered = tag == "ol")
            "li" -> "- " + children.trim().replace(Regex("\\s+"), " ") + "\n"
            "a" -> {
                val href = element.absUrl("href").ifBlank { baseUrl }
                val label = children.trim().ifBlank { href }
                "[$label]($href)"
            }
            "img" -> {
                val src = element.absUrl("src")
                if (src.isBlank()) "" else "![${element.attr("alt").trim()}]($src)"
            }
            "table" -> renderTable(element, baseUrl)
            "div", "section", "article", "main", "body", "html" -> children
            else -> children
        }
    }

    private fun renderList(list: Element, baseUrl: String, ordered: Boolean): String {
        val items = list.children().filter { it.normalName() == "li" }
        val rendered = items.mapIndexed { index, item ->
            val marker = if (ordered) "${index + 1}. " else "- "
            val text = item.childNodes().joinToString("") { renderNode(it, baseUrl) }
                .trim()
                .replace(Regex("\\s+"), " ")
            marker + text
        }.joinToString("\n")
        return "\n\n$rendered\n\n"
    }

    private fun renderTable(table: Element, baseUrl: String): String {
        val rows = table.select("tr")
        if (rows.isEmpty()) return ""
        val lines = rows.map { row ->
            val cells = row.select("th, td").map { cell ->
                cell.childNodes().joinToString("") { renderNode(it, baseUrl) }
                    .trim()
                    .replace("|", "\\|")
                    .replace(Regex("\\s+"), " ")
            }
            "| " + cells.joinToString(" | ") + " |"
        }.toMutableList()
        val firstRow = rows.firstOrNull()
        if (lines.isNotEmpty() && firstRow != null) {
            val firstCells = firstRow.select("th, td").size.coerceAtLeast(1)
            lines.add(1, "| " + List(firstCells) { "---" }.joinToString(" | ") + " |")
        }
        return "\n\n" + lines.joinToString("\n") + "\n\n"
    }

    private fun parseBingRss(xml: String): List<SearchResult> {
        val itemRegex = Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val titleRegex = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val linkRegex = Regex("<link>(.*?)</link>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val descRegex = Regex("<description>(.*?)</description>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        return itemRegex.findAll(xml).mapNotNull { match ->
            val item = match.groupValues[1]
            val title = titleRegex.find(item)?.groupValues?.get(1)?.let(::decodeXml)?.trim().orEmpty()
            val link = linkRegex.find(item)?.groupValues?.get(1)?.let(::decodeXml)?.trim().orEmpty()
            if (title.isBlank() || link.isBlank()) return@mapNotNull null
            val snippet = descRegex.find(item)?.groupValues?.get(1)
                ?.let(::decodeXml)?.trim().orEmpty()
            SearchResult(title, link, snippet)
        }.toList()
    }

    private fun decodeXml(text: String): String = text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    private fun errorJson(message: String): String =
        buildJsonObject { put("error", message) }.toString()

    private object PublicOnlyDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val normalized = hostname.trim().lowercase().trimEnd('.')
            if (normalized.isEmpty() ||
                normalized == "localhost" ||
                normalized.endsWith(".localhost")
            ) {
                throw UnknownHostException("Refusing to fetch local or private-network host: $hostname")
            }
            val addresses = try {
                Dns.SYSTEM.lookup(hostname)
            } catch (e: UnknownHostException) {
                throw e
            } catch (e: Exception) {
                throw UnknownHostException("Could not resolve $hostname: ${e.message}")
            }
            if (addresses.isEmpty() || addresses.any { WebSearchMcpServer.isBlockedAddress(it) }) {
                throw UnknownHostException("Refusing to fetch local or private-network host: $hostname")
            }
            return addresses
        }
    }

    private data class SearchResult(
        val title: String,
        val url: String,
        val snippet: String
    )

    private data class FetchedPage(
        val finalUrl: String,
        val contentType: String,
        val body: String
    )

    private data class ConvertedPage(
        val title: String,
        val markdown: String
    )

    companion object {
        const val DEFAULT_ENDPOINT = "https://www.bing.com/search"
        private const val DEFAULT_COUNT = 5
        private const val MAX_COUNT = 10
        private const val DEFAULT_FETCH_CHARS = 12_000
        private const val MIN_FETCH_CHARS = 500
        private const val MAX_FETCH_CHARS = 30_000
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        internal fun isBlockedAddress(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress ||
                address.isLoopbackAddress ||
                address.isLinkLocalAddress ||
                address.isSiteLocalAddress ||
                address.isMulticastAddress
            ) return true
            val bytes = address.address
            if (bytes.size == 4) return isBlockedIpv4(bytes)
            if (bytes.size == 16) {
                if (isUniqueLocalIpv6(bytes)) return true
                // IPv4-mapped IPv6 address: ::ffff:a.b.c.d
                if (bytes.sliceArray(0 until 10).all { it == 0.toByte() } &&
                    bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
                ) {
                    return isBlockedIpv4(bytes.sliceArray(12 until 16))
                }
            }
            return false
        }

        private fun isBlockedIpv4(b: ByteArray): Boolean {
            val first = b[0].toInt() and 0xFF
            val second = b[1].toInt() and 0xFF
            val third = b[2].toInt() and 0xFF
            return first == 0 ||                          // 0.0.0.0/8
                first == 10 ||                             // 10.0.0.0/8
                first == 100 && second in 64..127 ||       // 100.64.0.0/10 CGNAT
                first == 127 ||                            // 127.0.0.0/8
                first == 169 && second == 254 ||           // 169.254.0.0/16
                first == 172 && second in 16..31 ||        // 172.16.0.0/12
                first == 192 && second == 0 && third == 0 || // 192.0.0.0/24
                first == 192 && second == 168 ||           // 192.168.0.0/16
                first == 198 && second in 18..19 ||        // 198.18.0.0/15
                first >= 224                               // multicast + reserved + broadcast
        }

        private fun isUniqueLocalIpv6(bytes: ByteArray): Boolean =
            bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC
    }
}
