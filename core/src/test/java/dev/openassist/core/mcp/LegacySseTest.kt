package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class LegacySseTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `falls back to legacy http plus sse transport`() = runBlocking {
        val server = FakeLegacyMcpServer()
        server.start()
        try {
            val config = McpServerConfig(
                id = "legacy",
                name = "Legacy",
                url = "http://127.0.0.1:${server.port}/mcp",
                allowInsecureTls = true
            )
            val client = McpClient()
            val tools = client.listTools(config)
            assertEquals(listOf("legacy_tool"), tools.map { it.name })
            val result = client.callTool(config, "legacy_tool", "{}")
            assertEquals("legacy-result", result)
        } finally {
            server.close()
        }
    }

    private inner class FakeLegacyMcpServer {
        private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = serverSocket.localPort
        private val clients = ConcurrentLinkedQueue<Socket>()
        private var sseOutput: OutputStream? = null
        @Volatile private var running = true

        fun start() {
            Thread {
                while (running) {
                    val socket = try {
                        serverSocket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    clients += socket
                    Thread { handle(socket) }.start()
                }
            }.apply { isDaemon = true }.start()
        }

        fun close() {
            running = false
            runCatching { serverSocket.close() }
            clients.forEach { runCatching { it.close() } }
        }

        private fun handle(socket: Socket) {
            try {
                val input = BufferedInputStream(socket.getInputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(" ")
                val method = parts.getOrNull(0).orEmpty()
                val path = parts.getOrNull(1).orEmpty()
                var contentLength = 0
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0 && line.substring(0, idx).trim().equals("Content-Length", ignoreCase = true)) {
                        contentLength = line.substring(idx + 1).trim().toIntOrNull() ?: 0
                    }
                }
                val body = if (contentLength > 0) {
                    val bytes = ByteArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = input.read(bytes, read, contentLength - read)
                        if (n < 0) break
                        read += n
                    }
                    String(bytes, 0, read, Charsets.UTF_8)
                } else ""
                when {
                    method == "GET" && path == "/mcp" -> handleSse(socket)
                    method == "POST" && path == "/mcp" -> {
                        writeSimple(socket, "405 Method Not Allowed", "")
                    }
                    method == "POST" && path == "/messages" -> {
                        writeSimple(socket, "202 Accepted", "")
                        handleMessage(body)
                    }
                    else -> writeSimple(socket, "404 Not Found", "")
                }
            } catch (_: Exception) {
            } finally {
                if (!clients.contains(socket) || socket.isClosed) runCatching { socket.close() }
            }
        }

        private fun readLine(input: InputStream): String? {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return if (bytes.size() == 0) null else bytes.toString(Charsets.UTF_8.name())
                if (b == '\n'.code) break
                if (b != '\r'.code) bytes.write(b)
            }
            return bytes.toString(Charsets.UTF_8.name())
        }

        private fun handleSse(socket: Socket) {
            val out = socket.getOutputStream()
            val headers = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream\r\n" +
                "Cache-Control: no-cache\r\n" +
                "Connection: keep-alive\r\n\r\n"
            out.write(headers.toByteArray(Charsets.US_ASCII))
            out.write("event: endpoint\ndata: /messages\n\n".toByteArray(Charsets.UTF_8))
            out.flush()
            sseOutput = out
            // Keep connection open.
            try {
                socket.getInputStream().read()
            } catch (_: Exception) {
            }
        }

        private fun handleMessage(body: String) {
            val obj = try {
                json.parseToJsonElement(body).jsonObject
            } catch (_: Exception) {
                return
            }
            val method = obj["method"]?.jsonPrimitive?.contentOrNull ?: return
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return
            val params = obj["params"]?.jsonObject
            val result = when (method) {
                "initialize" -> """{"protocolVersion":"2024-11-05","capabilities":{"tools":{}},"serverInfo":{"name":"legacy","version":"1"}}"""
                "tools/list" -> """{"tools":[{"name":"legacy_tool","description":"Legacy tool","inputSchema":{"type":"object"}}]}"""
                "tools/call" -> {
                    val name = params?.get("name")?.jsonPrimitive?.contentOrNull
                    if (name == "legacy_tool") {
                        """{"content":[{"type":"text","text":"legacy-result"}]}"""
                    } else {
                        """{"content":[{"type":"text","text":"unknown"}],"isError":true}"""
                    }
                }
                else -> """{}"""
            }
            val message = """{"jsonrpc":"2.0","id":$id,"result":$result}"""
            val out = sseOutput ?: return
            synchronized(this) {
                runCatching {
                    out.write("event: message\ndata: $message\n\n".toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }
        }

        private fun writeSimple(socket: Socket, status: String, body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val response = "HTTP/1.1 $status\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().write(response.toByteArray(Charsets.US_ASCII))
            if (bytes.isNotEmpty()) socket.getOutputStream().write(bytes)
            socket.getOutputStream().flush()
            runCatching { socket.close() }
        }
    }
}
