package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import java.net.URLEncoder
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpOAuthEdgeTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `manual client id uses basic auth with configured secret`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val tokenBodies = mutableListOf<String>()
        val tokenAuthHeaders = mutableListOf<String?>()
        var registerCalls = 0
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
                        """{"issuer":"$base","authorization_endpoint":"$base/authorize","token_endpoint":"$base/token","code_challenge_methods_supported":["S256"],"token_endpoint_auth_methods_supported":["client_secret_basic"]}"""
                    )
                    path == "/token" -> {
                        tokenBodies += request.body.readUtf8()
                        tokenAuthHeaders += request.getHeader("Authorization")
                        jsonResponse(
                            """{"access_token":"manual-token","token_type":"Bearer","expires_in":3600}"""
                        )
                    }
                    path == "/register" -> {
                        registerCalls++
                        MockResponse().setResponseCode(500)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        try {
            val config = McpServerConfig(
                id = "manual-client",
                name = "Manual",
                url = server.url("/mcp").toString(),
                clientId = "manual-id",
                allowInsecureTls = true
            )
            val store = InMemoryMcpCredentialStore()
            val oauth = McpOAuth(store)
            val secret = "s3cr:et/??"
            oauth.setManualClientSecret(config.id, secret)
            assertEquals(secret, oauth.getManualClientSecret(config.id))

            val launch = oauth.beginAuthorization(config)
            val authUrl = launch.authorizationUrl.toHttpUrl()
            assertEquals("manual-id", authUrl.queryParameter("client_id"))
            assertEquals(0, registerCalls)

            val token = oauth.completeAuthorization(
                config,
                launch.redirectUri,
                "${launch.redirectUri}?code=abc&state=${launch.state}"
            )
            assertEquals("manual-token", token.accessToken)
            val encodedId = urlEncode("manual-id")
            val encodedSecret = urlEncode(secret)
            val expectedAuth = "Basic " + Base64.getEncoder()
                .encodeToString("$encodedId:$encodedSecret".toByteArray(Charsets.UTF_8))
            assertEquals(expectedAuth, tokenAuthHeaders.single())
            val form = parseForm(tokenBodies.single())
            assertEquals("manual-id", form["client_id"])
            assertFalse(form.containsKey("client_secret"))
            assertTrue(form["code_verifier"]?.isNotBlank() == true)

            oauth.setManualClientSecret(config.id, "   ")
            assertEquals("", oauth.getManualClientSecret(config.id))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `callback validation rejects errors bad state redirect and missing pending flow`() = runBlocking {
        val store = InMemoryMcpCredentialStore()
        val oauth = McpOAuth(store)
        val config = McpServerConfig(id = "cb", name = "Callback", url = "https://example.com/mcp")
        val redirect = McpOAuth.DEFAULT_REDIRECT_URI
        val pending = McpOAuthPending(
            serverId = config.id,
            state = "expected-state",
            codeVerifier = "verifier",
            redirectUri = redirect,
            tokenEndpoint = "https://example.com/token",
            clientId = "client",
            clientSecret = "",
            tokenEndpointAuthMethod = "none",
            resource = "https://example.com/mcp",
            authorizationEndpoint = "https://example.com/authorize"
        )
        store.put(
            "mcp_oauth_pending_${config.id}",
            json.encodeToString(McpOAuthPending.serializer(), pending)
        )

        assertTrue(
            failure(oauth, config, redirect, "not a url")
                .contains("Invalid OAuth callback URI")
        )
        assertEquals(
            "Authorization failed: access_denied — User denied",
            failure(oauth, config, redirect, "$redirect?error=access_denied&error_description=User%20denied")
        )
        assertTrue(
            failure(oauth, config, redirect, "$redirect?state=expected-state")
                .contains("did not include an authorization code")
        )
        assertTrue(
            failure(oauth, config, redirect, "$redirect?code=abc&state=wrong")
                .contains("state parameter mismatch")
        )
        assertTrue(
            failure(
                oauth,
                config,
                "http://127.0.0.1:9999/callback",
                "$redirect?code=abc&state=expected-state"
            ).contains("redirect URI mismatch")
        )
        assertNotNull(store.get("mcp_oauth_pending_${config.id}"))

        val missing = config.copy(id = "missing-flow")
        assertTrue(
            failure(oauth, missing, redirect, "$redirect?code=abc&state=expected-state")
                .contains("No pending OAuth authorization for this server")
        )
    }

    @Test
    fun `expired token refresh failures surface authorization errors and keep old state`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val tokenBodies = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: request.path.orEmpty()
                return if (path == "/token") {
                    tokenBodies += request.body.readUtf8()
                    jsonResponse(
                        """{"error":"invalid_grant","error_description":"refresh expired"}""",
                        code = 400
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
            }
        }
        try {
            val config = McpServerConfig(
                id = "refresh-fail",
                name = "Refresh",
                url = server.url("/mcp").toString(),
                allowInsecureTls = true
            )
            val store = InMemoryMcpCredentialStore()
            val oauth = McpOAuth(store)
            oauth.saveState(
                config.id,
                McpOAuthState(
                    clientId = "client",
                    tokenEndpoint = server.url("/token").toString(),
                    resource = server.url("/mcp").toString().trimEnd('/'),
                    token = McpOAuthToken(
                        accessToken = "old-token",
                        refreshToken = "refresh-1",
                        expiresAtMillis = 1L
                    )
                )
            )

            val error = try {
                oauth.getToken(config)
                null
            } catch (e: McpAuthRequiredException) {
                e
            }
            assertNotNull(error)
            assertTrue(error!!.message!!.contains("OAuth token refresh failed"))
            assertTrue(error.message!!.contains("invalid_grant"))
            assertTrue(error.message!!.contains("refresh expired"))
            assertEquals("old-token", oauth.getState(config.id)?.token?.accessToken)
            val form = parseForm(tokenBodies.single())
            assertEquals("refresh_token", form["grant_type"])
            assertEquals("refresh-1", form["refresh_token"])
            assertEquals("client", form["client_id"])
            assertEquals(server.url("/mcp").toString().trimEnd('/'), form["resource"])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `expired token without refresh token falls back unless force refresh`() = runBlocking {
        val store = InMemoryMcpCredentialStore()
        val oauth = McpOAuth(store)
        val config = McpServerConfig(
            id = "no-refresh",
            name = "No Refresh",
            url = "https://example.com/mcp"
        )
        oauth.saveState(
            config.id,
            McpOAuthState(
                clientId = "client",
                tokenEndpoint = "https://example.com/token",
                resource = "https://example.com/mcp",
                token = McpOAuthToken(
                    accessToken = "still-usable",
                    refreshToken = null,
                    expiresAtMillis = 1L
                )
            )
        )

        assertEquals("still-usable", oauth.getToken(config)?.accessToken)
        assertNull(oauth.getToken(config, forceRefresh = true))
    }

    @Test
    fun `signOut clears only the selected server token and pending state`() {
        val store = InMemoryMcpCredentialStore()
        val client = McpClient(credentials = store)
        client.oauth.saveState("one", McpOAuthState(clientId = "c1", token = McpOAuthToken("t1")))
        client.oauth.saveState("two", McpOAuthState(clientId = "c2", token = McpOAuthToken("t2")))
        store.put("mcp_oauth_pending_one", "pending")
        store.put("mcp_oauth_pending_two", "pending")

        client.signOut("one")

        assertNull(client.oauth.getState("one"))
        assertFalse(client.oauth.hasToken("one"))
        assertNull(store.get("mcp_oauth_state_one"))
        assertNull(store.get("mcp_oauth_pending_one"))
        assertEquals("t2", client.oauth.getState("two")?.token?.accessToken)
        assertEquals("pending", store.get("mcp_oauth_pending_two"))
    }

    private suspend fun failure(
        oauth: McpOAuth,
        config: McpServerConfig,
        redirectUri: String,
        callbackUri: String
    ): String = try {
        oauth.completeAuthorization(config, redirectUri, callbackUri)
        throw AssertionError("Expected authorization to fail")
    } catch (e: McpException) {
        e.message.orEmpty()
    }

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun parseForm(body: String): Map<String, String> =
        body.split('&').mapNotNull { pair ->
            val index = pair.indexOf('=')
            if (index <= 0) return@mapNotNull null
            java.net.URLDecoder.decode(pair.substring(0, index), "UTF-8") to
                java.net.URLDecoder.decode(pair.substring(index + 1), "UTF-8")
        }.toMap()
}
