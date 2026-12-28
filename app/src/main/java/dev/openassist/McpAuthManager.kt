package dev.openassist

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.openassist.core.data.OpenAssistRepository
import dev.openassist.core.mcp.McpOAuth
import dev.openassist.core.model.McpServerConfig
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class McpAuthFlowStatus(
    val running: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

/**
 * Runs the native-app OAuth callback loopback server (RFC 8252 / MCP OAuth:
 * http://127.0.0.1:53682/callback) and the browser authorization flow.
 */
class McpAuthManager(
    private val appContext: Context,
    private val repo: OpenAssistRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val sockets = ConcurrentHashMap<String, ServerSocket>()
    private val _states = MutableStateFlow<Map<String, McpAuthFlowStatus>>(emptyMap())
    val states: StateFlow<Map<String, McpAuthFlowStatus>> = _states.asStateFlow()

    fun start(server: McpServerConfig, extraScope: String? = null) {
        jobs.remove(server.id)?.cancel()
        sockets.remove(server.id)?.let { runCatching { it.close() } }
        update(server.id, McpAuthFlowStatus(running = true, message = "Discovering OAuth metadata…"))
        val job = scope.launch {
            var serverSocket: ServerSocket? = null
            try {
                val launch = repo.beginMcpAuthorization(
                    server = server,
                    redirectUri = McpOAuth.DEFAULT_REDIRECT_URI,
                    extraScope = extraScope
                )
                val port = Uri.parse(launch.redirectUri).port
                    .takeIf { it > 0 } ?: McpOAuth.DEFAULT_LOOPBACK_PORT
                serverSocket = try {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
                        soTimeout = 10 * 60 * 1000
                    }
                } catch (e: Exception) {
                    throw IllegalStateException(
                        "Could not bind OAuth callback port $port: ${e.message}"
                    )
                }.also { sockets[server.id] = it }
                update(server.id, McpAuthFlowStatus(
                    running = true,
                    message = "Complete authorization in your browser, then return here."
                ))
                withContext(Dispatchers.Main) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(launch.authorizationUrl))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(intent)
                }
                val callbackUri = acceptCallback(serverSocket, port)
                update(server.id, McpAuthFlowStatus(
                    running = true,
                    message = "Exchanging authorization code for tokens…"
                ))
                val token = repo.completeMcpAuthorization(server, launch.redirectUri, callbackUri)
                update(server.id, McpAuthFlowStatus(
                    running = false,
                    message = if (token.expiresAtMillis != null) {
                        "Authorized (access token expires shortly; refresh token stored)."
                    } else {
                        "Authorized."
                    }
                ))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                update(server.id, McpAuthFlowStatus(
                    running = false,
                    error = "Timed out waiting for the browser to finish authorization"
                ))
            } catch (e: Exception) {
                update(server.id, McpAuthFlowStatus(
                    running = false,
                    error = e.message ?: "Authorization failed"
                ))
            } finally {
                serverSocket?.let { socket ->
                    sockets.remove(server.id, socket)
                    runCatching { socket.close() }
                }
            }
        }
        jobs[server.id] = job
    }

    fun signOut(serverId: String) {
        jobs.remove(serverId)?.cancel()
        sockets.remove(serverId)?.let { runCatching { it.close() } }
        repo.signOutMcp(serverId)
        update(serverId, McpAuthFlowStatus(running = false, message = "Signed out"))
    }

    fun clearStatus(serverId: String) {
        _states.value = _states.value - serverId
    }

    private fun update(serverId: String, status: McpAuthFlowStatus) {
        _states.value = _states.value + (serverId to status)
    }

    internal suspend fun acceptCallback(server: ServerSocket, port: Int): String =
        withContext(Dispatchers.IO) {
            var attempts = 0
            while (attempts < 5) {
                attempts++
                val socket = server.accept()
                try {
                    socket.soTimeout = 15_000
                    val input = BufferedInputStream(socket.getInputStream())
                    val requestLine = readLine(input) ?: ""
                    // Drain headers.
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                    }
                    val target = parseOAuthCallbackTarget(requestLine)
                    val path = oauthCallbackPath(target)
                    if (path != "/callback") {
                        writeHttpResponse(
                            socket = socket,
                            status = "400 Bad Request",
                            body = "<html><body>Invalid OAuth callback path.</body></html>"
                        )
                        continue
                    }
                    val callbackUri = "http://127.0.0.1:$port$target"
                    writeHttpResponse(
                        socket = socket,
                        status = "200 OK",
                        body = oauthCallbackHtml(target)
                    )
                    return@withContext callbackUri
                } finally {
                    runCatching { socket.close() }
                }
            }
            throw IllegalStateException("No valid OAuth callback received")
        }

    private fun readLine(input: BufferedInputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) {
                return if (bytes.size() == 0) null else bytes.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) bytes.write(b)
            if (bytes.size() > 8192) break
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun writeHttpResponse(socket: java.net.Socket, status: String, body: String) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        runCatching {
            socket.getOutputStream().write(header)
            socket.getOutputStream().write(bodyBytes)
            socket.getOutputStream().flush()
        }
    }
}


internal fun parseOAuthCallbackTarget(requestLine: String): String =
    requestLine.split(" ").getOrNull(1)?.takeIf { it.isNotBlank() } ?: "/"

internal fun oauthCallbackPath(target: String): String = target.substringBefore('?')

internal fun oauthCallbackHtml(target: String): String {
    val hasCode = target.contains("code=")
    val hasError = target.contains("error=")
    return when {
        hasError -> "<html><body><h2>Authorization failed</h2><p>You can close this window and return to OpenAssist.</p></body></html>"
        hasCode -> "<html><body><h2>Authorization complete</h2><p>You can close this window and return to OpenAssist.</p></body></html>"
        else -> "<html><body><h2>Waiting for authorization</h2></body></html>"
    }
}
