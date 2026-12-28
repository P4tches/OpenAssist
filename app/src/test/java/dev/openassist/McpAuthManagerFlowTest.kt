package dev.openassist

import android.content.Context
import dev.openassist.core.data.OpenAssistRepository
import dev.openassist.core.model.McpServerConfig
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class McpAuthManagerFlowTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private fun manager(): McpAuthManager =
        McpAuthManager(context, OpenAssistRepository(context))

    @Test
    fun `loopback callback server rejects wrong paths then returns the accepted callback`() = runBlocking {
        val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = serverSocket.localPort
        try {
            val accepted = async(Dispatchers.IO) {
                manager().acceptCallback(serverSocket, port)
            }
            val rejected = sendRequest(port, "/favicon.ico")
            assertTrue(rejected.contains("400 Bad Request"))
            assertTrue(rejected.contains("Invalid OAuth callback path"))

            val callback = sendRequest(port, "/callback?code=abc&state=xyz")
            assertTrue(callback.contains("200 OK"))
            assertTrue(callback.contains("Authorization complete"))

            val callbackUri = withTimeout(3_000) { accepted.await() }
            assertEquals("http://127.0.0.1:$port/callback?code=abc&state=xyz", callbackUri)
        } finally {
            serverSocket.close()
        }
    }

    @Test
    fun `loopback callback server gives up after five invalid requests`() = runBlocking {
        val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = serverSocket.localPort
        try {
            val accepted = async(Dispatchers.IO) {
                runCatching { manager().acceptCallback(serverSocket, port) }
            }
            repeat(5) {
                val response = sendRequest(port, "/not-callback-$it")
                assertTrue(response.contains("400 Bad Request"))
            }
            val result = withTimeout(3_000) { accepted.await() }
            val error = result.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertTrue(error?.message.orEmpty().contains("No valid OAuth callback received"))
        } finally {
            serverSocket.close()
        }
    }

    @Test
    fun `start reports discovery failure and signOut and clearStatus update flow state`() {
        val manager = manager()
        manager.start(McpServerConfig(id = "bad", name = "Bad", url = "not a url", allowInsecureTls = true))
        val deadline = System.currentTimeMillis() + 3_000
        while (manager.states.value["bad"]?.error == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        val failed = manager.states.value["bad"]
        assertTrue(failed?.running == false)
        assertTrue(failed?.error.orEmpty().contains("Invalid MCP server URL"))

        manager.signOut("bad")
        assertEquals(McpAuthFlowStatus(running = false, message = "Signed out"), manager.states.value["bad"])
        manager.clearStatus("bad")
        assertFalse(manager.states.value.containsKey("bad"))
    }

    private fun sendRequest(port: Int, target: String): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 2_000
            socket.getOutputStream().write(
                "GET $target HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII)
            )
            socket.getOutputStream().flush()
            return socket.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        }
    }
}
