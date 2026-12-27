package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpOAuthTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `discovers oauth metadata registers client and stores refreshable token`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val store = InMemoryMcpCredentialStore()
        val dcrBodies = mutableListOf<String>()
        val tokenBodies = mutableListOf<String>()
        val mcpRequests = mutableListOf<String>()
        val mcpAuthHeaders = mutableListOf<String?>()
        val issuer = server.url("/tenant1").toString()
        val redirectUri = McpOAuth.DEFAULT_REDIRECT_URI
        var access1Rejected = true

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: request.path.orEmpty()
                val base = server.url("/").toString().trimEnd('/')
                return when {
                    path == "/mcp" && request.method == "GET" -> MockResponse().setResponseCode(405)
                    path == "/mcp" && request.method == "POST" -> {
                        val body = request.body.readUtf8()
                        mcpRequests += body
                        val auth = request.getHeader("Authorization")
                        mcpAuthHeaders += auth
                        val obj = json.parseToJsonElement(body).jsonObject
                        val method = obj["method"]?.jsonPrimitive?.contentOrNull
                        val id = obj["id"]?.jsonPrimitive?.intOrNull
                        if (method == "initialize" &&
                            request.getHeader("Authorization") != "Bearer access-2"
                        ) {
                            if (access1Rejected && auth == "Bearer access-1") {
                                access1Rejected = false
                                return MockResponse()
                                    .setResponseCode(401)
                                    .setHeader(
                                        "WWW-Authenticate",
                                        "Bearer resource_metadata=\"$base/.well-known/oauth-protected-resource/mcp\""
                                    )
                            }
                            return MockResponse().setResponseCode(401).setHeader(
                                "WWW-Authenticate",
                                "Bearer resource_metadata=\"$base/.well-known/oauth-protected-resource/mcp\", scope=\"files:read\""
                            )
                        }
                        if (id == null) return MockResponse().setResponseCode(202)
                        when (method) {
                            "initialize" -> MockResponse()
                                .setResponseCode(200)
                                .setHeader("Content-Type", "application/json")
                                .setHeader("Mcp-Session-Id", "sess-oauth")
                                .setBody(
                                    """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-11-25","capabilities":{"tools":{}},"serverInfo":{"name":"oauth-test","version":"1"}}}"""
                                )
                            "tools/list" -> MockResponse()
                                .setResponseCode(200)
                                .setHeader("Content-Type", "application/json")
                                .setBody(
                                    """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"secure_tool","description":"Needs auth","inputSchema":{"type":"object"}}]}}"""
                                )
                            else -> MockResponse().setResponseCode(202)
                        }
                    }
                    path == "/.well-known/oauth-protected-resource/mcp" -> jsonResponse(
                        """{"resource":"$base/mcp","authorization_servers":["$issuer"],"scopes_supported":["files:read","files:write"]}"""
                    )
                    path == "/.well-known/oauth-authorization-server/tenant1" -> jsonResponse(
                        """{"issuer":"$issuer","authorization_endpoint":"$base/authorize","token_endpoint":"$base/token","registration_endpoint":"$base/register","code_challenge_methods_supported":["S256"],"token_endpoint_auth_methods_supported":["client_secret_post"],"scopes_supported":["files:read","files:write"]}"""
                    )
                    path == "/register" -> {
                        val body = request.body.readUtf8()
                        dcrBodies += body
                        if (body.contains("\"token_endpoint_auth_method\":\"none\"")) {
                            MockResponse().setResponseCode(400).setBody(
                                """{"error":"invalid_client_metadata","error_description":"secret required"}"""
                            )
                        } else {
                            jsonResponse(
                                """{"client_id":"dyn-client","client_secret":"dyn-secret","token_endpoint_auth_method":"client_secret_post"}""",
                                code = 201
                            )
                        }
                    }
                    path == "/token" -> {
                        val body = request.body.readUtf8()
                        tokenBodies += body
                        val form = parseForm(body)
                        if (form["grant_type"] == "authorization_code") {
                            jsonResponse(
                                """{"access_token":"access-1","token_type":"Bearer","expires_in":3600,"refresh_token":"refresh-1","scope":"files:read"}"""
                            )
                        } else {
                            assertEquals("refresh_token", form["grant_type"])
                            assertEquals("refresh-1", form["refresh_token"])
                            assertEquals("dyn-client", form["client_id"])
                            assertEquals("dyn-secret", form["client_secret"])
                            assertEquals("$base/mcp", form["resource"])
                            jsonResponse(
                                """{"access_token":"access-2","token_type":"Bearer","expires_in":3600,"refresh_token":"refresh-2","scope":"files:read"}"""
                            )
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        try {
            val config = McpServerConfig(
                id = "oauth-server",
                name = "OAuth Test",
                url = server.url("/mcp").toString(),
                allowInsecureTls = true
            )
            val oauth = McpOAuth(store)
            val launch = oauth.beginAuthorization(config, redirectUri)
            val authUrl = launch.authorizationUrl.toHttpUrl()
            assertEquals("/authorize", authUrl.encodedPath)
            assertEquals("code", authUrl.queryParameter("response_type"))
            assertEquals("dyn-client", authUrl.queryParameter("client_id"))
            assertEquals(redirectUri, authUrl.queryParameter("redirect_uri"))
            assertEquals("S256", authUrl.queryParameter("code_challenge_method"))
            assertEquals("files:read", authUrl.queryParameter("scope"))
            assertEquals(server.url("/mcp").toString().trimEnd('/'), authUrl.queryParameter("resource"))
            assertNotNull(authUrl.queryParameter("code_challenge"))
            assertNotNull(authUrl.queryParameter("state"))
            assertEquals(2, dcrBodies.size)

            val pendingRaw = store.get("mcp_oauth_pending_${config.id}")
            assertNotNull(pendingRaw)
            val pending = json.decodeFromString(McpOAuthPending.serializer(), pendingRaw!!)
            val expectedChallenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256")
                    .digest(pending.codeVerifier.toByteArray(Charsets.US_ASCII))
            )
            assertEquals(expectedChallenge, authUrl.queryParameter("code_challenge"))

            val token = oauth.completeAuthorization(
                config,
                redirectUri,
                "$redirectUri?code=abc&state=${launch.state}"
            )
            assertEquals("access-1", token.accessToken)
            assertEquals("refresh-1", token.refreshToken)
            assertTrue(oauth.hasToken(config.id))
            val authCodeBody = parseForm(tokenBodies.first())
            assertEquals("authorization_code", authCodeBody["grant_type"])
            assertEquals("abc", authCodeBody["code"])
            assertEquals(pending.codeVerifier, authCodeBody["code_verifier"])
            assertEquals("dyn-secret", authCodeBody["client_secret"])
            assertEquals(server.url("/mcp").toString().trimEnd('/'), authCodeBody["resource"])

            // Reuse the stored token, get a 401, refresh it, and retry transparently.
            val client = McpClient(credentials = store)
            val tools = client.listTools(config)
            assertEquals(listOf("secure_tool"), tools.map { it.name })
            assertEquals(2, tokenBodies.size)
            assertEquals("Bearer access-1", mcpAuthHeaders.first { it == "Bearer access-1" })
            assertTrue(mcpAuthHeaders.any { it == "Bearer access-2" })
            val refreshedState = oauth.getState(config.id)!!
            assertEquals("access-2", refreshedState.token?.accessToken)
            assertEquals("refresh-2", refreshedState.token?.refreshToken)
            assertTrue(mcpRequests.any { it.contains("tools/list") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `cimd only server uses loopback same origin client id`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val tokenBodies = mutableListOf<String>()
        val base = server.url("/").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: request.path.orEmpty()
                return when {
                    path == "/mcp" && request.method == "POST" -> MockResponse()
                        .setResponseCode(401)
                        .setHeader(
                            "WWW-Authenticate",
                            "Bearer resource_metadata=\"$base/.well-known/oauth-protected-resource/mcp\""
                        )
                    path == "/.well-known/oauth-protected-resource/mcp" -> jsonResponse(
                        """{"resource":"$base/mcp","authorization_servers":["$base"]}"""
                    )
                    path == "/.well-known/oauth-authorization-server" -> jsonResponse(
                        """{"issuer":"$base","authorization_endpoint":"$base/authorize","token_endpoint":"$base/token","client_id_metadata_document_supported":true,"code_challenge_methods_supported":["S256"],"token_endpoint_auth_methods_supported":["none"]}"""
                    )
                    path == "/token" -> {
                        tokenBodies += request.body.readUtf8()
                        jsonResponse(
                            """{"access_token":"ha-token","token_type":"Bearer","expires_in":1800}"""
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        try {
            val config = McpServerConfig(
                id = "ha-cimd",
                name = "Home Assistant",
                url = server.url("/mcp").toString(),
                allowInsecureTls = true
            )
            val oauth = McpOAuth(InMemoryMcpCredentialStore())
            val redirectUri = McpOAuth.DEFAULT_REDIRECT_URI
            val launch = oauth.beginAuthorization(config, redirectUri)
            val authUrl = launch.authorizationUrl.toHttpUrl()
            assertEquals("http://127.0.0.1:53682/client-id", authUrl.queryParameter("client_id"))
            assertEquals(redirectUri, authUrl.queryParameter("redirect_uri"))
            assertEquals("S256", authUrl.queryParameter("code_challenge_method"))

            val token = oauth.completeAuthorization(
                config,
                redirectUri,
                "$redirectUri?code=abc&state=${launch.state}"
            )
            assertEquals("ha-token", token.accessToken)
            val form = parseForm(tokenBodies.single())
            assertEquals("http://127.0.0.1:53682/client-id", form["client_id"])
            assertEquals(null, form["client_secret"])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `insufficient scope surface required scope`() = runBlocking {
        val server = MockWebServer()
        val store = InMemoryMcpCredentialStore()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse()
                    .setResponseCode(403)
                    .setHeader(
                        "WWW-Authenticate",
                        "Bearer error=\"insufficient_scope\", scope=\"files:write\", resource_metadata=\"${server.url("/.well-known/oauth-protected-resource")}\""
                    )
        }
        server.start()
        try {
            val config = McpServerConfig(
                id = "scope-server",
                name = "Scope Test",
                url = server.url("/mcp").toString(),
                allowInsecureTls = true
            )
            val oauth = McpOAuth(store)
            oauth.saveState(
                config.id,
                McpOAuthState(
                    clientId = "c",
                    tokenEndpoint = server.url("/token").toString(),
                    resource = server.url("/mcp").toString().trimEnd('/'),
                    token = McpOAuthToken("access-1", expiresAtMillis = System.currentTimeMillis() + 3_600_000)
                )
            )
            val client = McpClient(credentials = store)
            val error = try {
                client.listTools(config)
                null
            } catch (e: McpAuthRequiredException) {
                e
            }
            assertNotNull(error)
            assertEquals("files:write", error!!.requiredScope)
            assertTrue(error.message!!.contains("additional permissions"))
        } finally {
            server.shutdown()
        }
    }

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    private fun parseForm(body: String): Map<String, String> =
        body.split('&').mapNotNull { pair ->
            val index = pair.indexOf('=')
            if (index <= 0) return@mapNotNull null
            java.net.URLDecoder.decode(pair.substring(0, index), "UTF-8") to
                java.net.URLDecoder.decode(pair.substring(index + 1), "UTF-8")
        }.toMap()
}
