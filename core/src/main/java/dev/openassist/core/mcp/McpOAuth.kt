package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.provider.HttpClientFactory
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class McpAuthRequiredException(
    message: String,
    val resourceMetadataUrl: String? = null,
    val requiredScope: String? = null
) : Exception(message)

data class McpAuthorizationLaunch(
    val authorizationUrl: String,
    val redirectUri: String,
    val state: String,
    val resource: String
)

data class McpOAuthDiscovery(
    val protectedResourceMetadataUrl: String?,
    val authorizationServer: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String?,
    val issuer: String,
    val scopesSupported: List<String>,
    val challengeScope: String?,
    val tokenEndpointAuthMethodsSupported: List<String>,
    val codeChallengeMethodsSupported: List<String>,
    val clientIdMetadataDocumentSupported: Boolean,
    val resource: String
)

/**
 * MCP OAuth 2.1 client: protected resource metadata discovery (RFC 9728),
 * authorization server metadata discovery (RFC 8414 / OIDC), dynamic client
 * registration (RFC 7591), pre-registered clients, PKCE S256, resource
 * indicators (RFC 8707), refresh tokens and encrypted token persistence.
 */
class McpOAuth(
    private val credentials: McpCredentialStore,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    companion object {
        const val PROTOCOL_VERSION = "2025-11-25"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        const val DEFAULT_LOOPBACK_PORT = 53682
        const val DEFAULT_REDIRECT_URI = "http://127.0.0.1:$DEFAULT_LOOPBACK_PORT/callback"

        fun canonicalResource(url: String): String {
            val parsed = url.trim().toHttpUrlOrNull()
                ?: throw McpException("Invalid MCP server URL: $url")
            val path = parsed.encodedPath.let { if (it == "/") "" else it.trimEnd('/') }
            return parsed.newBuilder()
                .encodedPath(path.ifEmpty { "/" })
                .fragment(null)
                .build()
                .toString()
                .trimEnd('/')
        }
    }

    fun getState(serverId: String): McpOAuthState? {
        val raw = credentials.get(stateKey(serverId)) ?: return null
        return try {
            json.decodeFromString(McpOAuthState.serializer(), raw)
        } catch (_: Exception) {
            null
        }
    }

    fun hasToken(serverId: String): Boolean = getState(serverId)?.token != null

    fun tokenScope(serverId: String): String? = getState(serverId)?.token?.scope

    fun saveState(serverId: String, state: McpOAuthState) {
        credentials.put(stateKey(serverId), json.encodeToString(McpOAuthState.serializer(), state))
    }

    fun clearState(serverId: String) {
        credentials.remove(stateKey(serverId))
        credentials.remove(pendingKey(serverId))
    }

    fun getManualClientSecret(serverId: String): String =
        credentials.get(manualSecretKey(serverId)).orEmpty()

    fun setManualClientSecret(serverId: String, secret: String) {
        if (secret.isBlank()) credentials.remove(manualSecretKey(serverId))
        else credentials.put(manualSecretKey(serverId), secret)
    }

    private fun stateKey(serverId: String) = "mcp_oauth_state_$serverId"
    private fun pendingKey(serverId: String) = "mcp_oauth_pending_$serverId"
    private fun manualSecretKey(serverId: String) = "mcp_oauth_manual_secret_$serverId"

    suspend fun discover(config: McpServerConfig): McpOAuthDiscovery = withContext(Dispatchers.IO) {
        val serverUrl = config.url.trim().toHttpUrlOrNull()
            ?: throw McpException("Invalid MCP server URL: ${config.url}")
        val client = HttpClientFactory.buildForUrl(serverUrl.toString(), config.allowInsecureTls)
        var challenge: Map<String, String> = emptyMap()
        var resourceMetadataUrl: String? = null
        var protectedResourceJson: JsonObject? = null

        if (config.authorizationServer.isBlank()) {
            // Probe the MCP endpoint without a token to obtain WWW-Authenticate.
            val probe = probeEndpoint(client, config)
            challenge = probe
            val metadataUrl = challenge["resource_metadata"]
            if (!metadataUrl.isNullOrBlank()) {
                resourceMetadataUrl = serverUrl.resolve(metadataUrl)?.toString() ?: metadataUrl
                protectedResourceJson = fetchJson(client, config, resourceMetadataUrl)
            }
            if (protectedResourceJson == null) {
                for (candidate in protectedResourceCandidates(serverUrl)) {
                    val body = try {
                        fetchJson(client, config, candidate)
                    } catch (_: Exception) {
                        null
                    }
                    if (body != null) {
                        protectedResourceJson = body
                        resourceMetadataUrl = candidate
                        break
                    }
                }
            }
        }

        val authorizationServers = (protectedResourceJson?.get("authorization_servers") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val issuer = when {
            config.authorizationServer.isNotBlank() -> config.authorizationServer.trim()
            authorizationServers.isNotEmpty() -> authorizationServers.first()
            else -> throw McpAuthRequiredException(
                "Could not discover an OAuth authorization server for this MCP server",
                resourceMetadataUrl = resourceMetadataUrl
            )
        }

        val asMetadata = discoverAuthorizationServer(client, config, issuer)
            ?: throw McpAuthRequiredException(
                "Could not discover OAuth authorization server metadata for $issuer",
                resourceMetadataUrl = resourceMetadataUrl
            )
        val codeChallengeMethods = stringList(asMetadata["code_challenge_methods_supported"])
        if ("S256" !in codeChallengeMethods) {
            throw McpException(
                "Authorization server does not advertise PKCE S256 support; refusing to continue"
            )
        }
        val authEndpoint = asMetadata["authorization_endpoint"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: throw McpAuthRequiredException("Authorization server metadata has no authorization_endpoint")
        val tokenEndpoint = asMetadata["token_endpoint"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: throw McpAuthRequiredException("Authorization server metadata has no token_endpoint")
        validateEndpoint(authEndpoint, config.allowInsecureTls, "authorization_endpoint")
        validateEndpoint(tokenEndpoint, config.allowInsecureTls, "token_endpoint")
        val registrationEndpoint = asMetadata["registration_endpoint"]
            ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        if (registrationEndpoint != null) {
            validateEndpoint(registrationEndpoint, config.allowInsecureTls, "registration_endpoint")
        }
        val prmScopes = protectedResourceJson?.let { stringList(it["scopes_supported"]) }.orEmpty()
        val asScopes = stringList(asMetadata["scopes_supported"])
        val scopes = if (prmScopes.isNotEmpty()) prmScopes else asScopes

        McpOAuthDiscovery(
            protectedResourceMetadataUrl = resourceMetadataUrl,
            authorizationServer = issuer,
            authorizationEndpoint = authEndpoint,
            tokenEndpoint = tokenEndpoint,
            registrationEndpoint = registrationEndpoint,
            issuer = asMetadata["issuer"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: issuer,
            scopesSupported = scopes,
            challengeScope = challenge["scope"]?.takeIf { it.isNotBlank() },
            tokenEndpointAuthMethodsSupported = stringList(asMetadata["token_endpoint_auth_methods_supported"]),
            codeChallengeMethodsSupported = codeChallengeMethods,
            clientIdMetadataDocumentSupported =
                asMetadata["client_id_metadata_document_supported"]?.jsonPrimitive?.booleanOrNull == true,
            resource = canonicalResource(serverUrl.toString())
        )
    }

    suspend fun beginAuthorization(
        config: McpServerConfig,
        redirectUri: String = DEFAULT_REDIRECT_URI,
        extraScope: String? = null
    ): McpAuthorizationLaunch = withContext(Dispatchers.IO) {
        val discovery = discover(config)
        val existing = getState(config.id)
        val client = resolveClient(config, discovery, existing, redirectUri)
        val scope = listOf(
            extraScope,
            config.oauthScopes.takeIf { it.isNotBlank() },
            discovery.challengeScope,
            discovery.scopesSupported.takeIf { it.isNotEmpty() }?.joinToString(" ")
        ).firstOrNull { !it.isNullOrBlank() }?.trim()

        val state = McpOAuthState(
            clientId = client.clientId,
            clientSecret = client.clientSecret,
            tokenEndpoint = discovery.tokenEndpoint,
            tokenEndpointAuthMethod = client.authMethod,
            resource = discovery.resource,
            redirectUri = redirectUri,
            authorizationEndpoint = discovery.authorizationEndpoint,
            registrationEndpoint = discovery.registrationEndpoint.orEmpty(),
            issuer = discovery.issuer,
            scopesSupported = discovery.scopesSupported,
            scope = scope,
            token = existing?.token
        )
        saveState(config.id, state)

        val verifier = randomToken(48)
        val challenge = pkceChallenge(verifier)
        val oauthState = randomToken(24)
        val pending = McpOAuthPending(
            serverId = config.id,
            state = oauthState,
            codeVerifier = verifier,
            redirectUri = redirectUri,
            tokenEndpoint = discovery.tokenEndpoint,
            clientId = client.clientId,
            clientSecret = client.clientSecret,
            tokenEndpointAuthMethod = client.authMethod,
            resource = discovery.resource,
            authorizationEndpoint = discovery.authorizationEndpoint,
            registrationEndpoint = discovery.registrationEndpoint.orEmpty(),
            issuer = discovery.issuer,
            scopesSupported = discovery.scopesSupported,
            scope = scope
        )
        credentials.put(
            pendingKey(config.id),
            json.encodeToString(McpOAuthPending.serializer(), pending)
        )

        val authUrl = discovery.authorizationEndpoint.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("response_type", "code")
            ?.addQueryParameter("client_id", client.clientId)
            ?.addQueryParameter("redirect_uri", redirectUri)
            ?.addQueryParameter("code_challenge", challenge)
            ?.addQueryParameter("code_challenge_method", "S256")
            ?.addQueryParameter("state", oauthState)
            ?.addQueryParameter("resource", discovery.resource)
            ?.apply {
                if (!scope.isNullOrBlank()) addQueryParameter("scope", scope)
            }
            ?.build()
            ?.toString()
            ?: throw McpException("Invalid authorization endpoint: ${discovery.authorizationEndpoint}")
        McpAuthorizationLaunch(authUrl, redirectUri, oauthState, discovery.resource)
    }

    suspend fun completeAuthorization(
        config: McpServerConfig,
        redirectUri: String,
        callbackUri: String
    ): McpOAuthToken = withContext(Dispatchers.IO) {
        val callback = callbackUri.toHttpUrlOrNull()
            ?: throw McpException("Invalid OAuth callback URI")
        callback.queryParameter("error")?.let { error ->
            val description = callback.queryParameter("error_description").orEmpty()
            throw McpException("Authorization failed: $error" + if (description.isBlank()) "" else " — $description")
        }
        val code = callback.queryParameter("code")?.takeIf { it.isNotBlank() }
            ?: throw McpException("OAuth callback did not include an authorization code")
        val returnedState = callback.queryParameter("state")
        val pendingRaw = credentials.get(pendingKey(config.id))
            ?: throw McpException("No pending OAuth authorization for this server")
        val pending = json.decodeFromString(McpOAuthPending.serializer(), pendingRaw)
        if (returnedState != pending.state) {
            throw McpException("OAuth state parameter mismatch; authorization aborted")
        }
        if (pending.redirectUri != redirectUri) {
            throw McpException("OAuth redirect URI mismatch")
        }

        val client = HttpClientFactory.buildForUrl(pending.tokenEndpoint, config.allowInsecureTls)
        val token = requestToken(
            client = client,
            tokenEndpoint = pending.tokenEndpoint,
            form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", pending.redirectUri)
                .add("code_verifier", pending.codeVerifier)
                .add("resource", pending.resource),
            clientId = pending.clientId,
            clientSecret = pending.clientSecret,
            authMethod = pending.tokenEndpointAuthMethod,
            previousRefreshToken = null
        )
        val newState = McpOAuthState(
            clientId = pending.clientId,
            clientSecret = pending.clientSecret,
            tokenEndpoint = pending.tokenEndpoint,
            tokenEndpointAuthMethod = pending.tokenEndpointAuthMethod,
            resource = pending.resource,
            redirectUri = pending.redirectUri,
            authorizationEndpoint = pending.authorizationEndpoint,
            registrationEndpoint = pending.registrationEndpoint,
            issuer = pending.issuer,
            scopesSupported = pending.scopesSupported,
            scope = pending.scope,
            token = token
        )
        saveState(config.id, newState)
        credentials.remove(pendingKey(config.id))
        token
    }

    suspend fun getToken(
        config: McpServerConfig,
        forceRefresh: Boolean = false
    ): McpOAuthToken? = withContext(Dispatchers.IO) {
        val state = getState(config.id) ?: return@withContext null
        val current = state.token ?: return@withContext null
        if (!forceRefresh && !current.isExpired()) return@withContext current
        val refreshToken = current.refreshToken?.takeIf { it.isNotBlank() }
            ?: return@withContext if (forceRefresh) null else current
        if (state.tokenEndpoint.isBlank()) return@withContext null
        val tokenEndpoint = state.tokenEndpoint
        val client = HttpClientFactory.buildForUrl(tokenEndpoint, config.allowInsecureTls)
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("resource", state.resource.ifBlank { canonicalResource(config.url) })
        val refreshed = try {
            requestToken(
                client = client,
                tokenEndpoint = tokenEndpoint,
                form = form,
                clientId = state.clientId,
                clientSecret = state.clientSecret,
                authMethod = state.tokenEndpointAuthMethod,
                previousRefreshToken = refreshToken
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw McpAuthRequiredException(
                "OAuth token refresh failed: ${e.message ?: "unknown error"}"
            )
        }
        saveState(config.id, state.copy(token = refreshed))
        refreshed
    }

    private data class ResolvedClient(
        val clientId: String,
        val clientSecret: String,
        val authMethod: String
    )

    private fun loopbackMetadataClientId(redirectUri: String): String? {
        val parsed = redirectUri.toHttpUrlOrNull() ?: return null
        val host = parsed.host.lowercase()
        if (host != "127.0.0.1" && host != "localhost" && host != "::1") return null
        return parsed.newBuilder()
            .encodedPath("/client-id")
            .query(null)
            .fragment(null)
            .build()
            .toString()
    }

    private suspend fun resolveClient(
        config: McpServerConfig,
        discovery: McpOAuthDiscovery,
        existing: McpOAuthState?,
        redirectUri: String
    ): ResolvedClient {
        val manualId = config.clientId.trim()
        val manualSecret = getManualClientSecret(config.id)
        if (manualId.isNotBlank()) {
            val method = when {
                manualSecret.isBlank() -> "none"
                discovery.tokenEndpointAuthMethodsSupported.contains("client_secret_basic") ->
                    "client_secret_basic"
                else -> "client_secret_post"
            }
            return ResolvedClient(manualId, manualSecret, method)
        }
        if (existing != null &&
            existing.clientId.isNotBlank() &&
            existing.redirectUri == redirectUri &&
            existing.tokenEndpoint == discovery.tokenEndpoint &&
            existing.registrationEndpoint == discovery.registrationEndpoint.orEmpty()
        ) {
            return ResolvedClient(
                existing.clientId,
                existing.clientSecret,
                existing.tokenEndpointAuthMethod
            )
        }
        val registrationEndpoint = discovery.registrationEndpoint
            ?: if (discovery.clientIdMetadataDocumentSupported) {
                // OpenAssist cannot host a public CIMD document, so fall back to a
                // URL-shaped loopback client ID on the same origin as our redirect
                // URI. Home Assistant accepts same-origin redirect URIs via
                // IndieAuth and treats this as a valid native client identifier.
                val loopbackClientId = loopbackMetadataClientId(redirectUri)
                    ?: throw McpAuthRequiredException(
                        "Server supports Client ID Metadata Documents. Enter a client metadata URL as the OAuth client ID."
                    )
                return ResolvedClient(loopbackClientId, "", "none")
            } else {
                throw McpAuthRequiredException(
                    "No OAuth client ID configured and the server does not support dynamic client registration"
                )
            }
        val client = HttpClientFactory.buildForUrl(registrationEndpoint, config.allowInsecureTls)
        var lastError: String? = null
        for (method in listOf("none", "client_secret_post")) {
            val payload = buildJsonObject {
                put("client_name", "OpenAssist")
                put("client_uri", "https://openassist.invalid")
                put("redirect_uris", kotlinx.serialization.json.buildJsonArray {
                    add(JsonPrimitive(redirectUri))
                })
                put("grant_types", kotlinx.serialization.json.buildJsonArray {
                    add(JsonPrimitive("authorization_code"))
                    add(JsonPrimitive("refresh_token"))
                })
                put("response_types", kotlinx.serialization.json.buildJsonArray {
                    add(JsonPrimitive("code"))
                })
                put("token_endpoint_auth_method", method)
                val scope = discovery.challengeScope
                    ?: discovery.scopesSupported.takeIf { it.isNotEmpty() }?.joinToString(" ")
                    ?: config.oauthScopes.takeIf { it.isNotBlank() }
                if (!scope.isNullOrBlank()) put("scope", scope)
            }
            val request = Request.Builder()
                .url(registrationEndpoint)
                .header("Accept", "application/json")
                .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(JSON_MEDIA))
                .build()
            val response = try {
                client.newCall(request).execute()
            } catch (e: Exception) {
                throw McpException("Dynamic client registration failed: ${e.message}")
            }
            response.use { res ->
                val body = res.body?.string().orEmpty()
                if (res.isSuccessful) {
                    val parsed = try {
                        json.parseToJsonElement(body).jsonObject
                    } catch (e: Exception) {
                        throw McpException("Malformed dynamic client registration response")
                    }
                    val clientId = parsed["client_id"]?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                        ?: throw McpException("Registration response missing client_id")
                    val clientSecret = parsed["client_secret"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val authMethod = parsed["token_endpoint_auth_method"]?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                        ?: if (clientSecret.isBlank()) "none" else method
                    return ResolvedClient(clientId, clientSecret, authMethod)
                }
                lastError = oauthError(body, res.code)
            }
        }
        throw McpException("Dynamic client registration failed: ${lastError ?: "unknown error"}")
    }

    private suspend fun probeEndpoint(
        client: OkHttpClient,
        config: McpServerConfig
    ): Map<String, String> {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "initialize")
            put(
                "params",
                buildJsonObject {
                    put("protocolVersion", PROTOCOL_VERSION)
                    put("capabilities", buildJsonObject {})
                    put("clientInfo", buildJsonObject {
                        put("name", "OpenAssist")
                        put("version", "0.1.0")
                    })
                }
            )
        }
        val builder = Request.Builder()
            .url(config.url.trim())
            .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(JSON_MEDIA))
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
        config.headers.forEach { (key, value) ->
            if (key.isNotBlank()) builder.header(key.trim(), value)
        }
        return try {
            client.newCall(builder.build()).execute().use { response ->
                if (response.code != 401) return emptyMap()
                val headers = response.headers.values("WWW-Authenticate").joinToString(", ")
                parseBearerChallenge(headers)
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun parseBearerChallenge(header: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        if (header.isBlank()) return result
        val bearerIndex = header.indexOf("Bearer", ignoreCase = true)
        val section = if (bearerIndex >= 0) header.substring(bearerIndex) else header
        val quoted = Regex("""([A-Za-z0-9_-]+)\s*=\s*"((?:\\.|[^"])*)"""")
        quoted.findAll(section).forEach { match ->
            result[match.groupValues[1].lowercase()] =
                match.groupValues[2].replace("\\\"", "\"").replace("\\\\", "\\")
        }
        val unquoted = Regex("""([A-Za-z0-9_-]+)\s*=\s*([^\s,]+)""")
        unquoted.findAll(section).forEach { match ->
            val key = match.groupValues[1].lowercase()
            if (key !in result) result[key] = match.groupValues[2].trim('"')
        }
        return result
    }

    private fun protectedResourceCandidates(serverUrl: HttpUrl): List<String> {
        val path = serverUrl.encodedPath.let { if (it == "/") "" else it.trimEnd('/') }
        val candidates = mutableListOf<String>()
        val pathInsert = serverUrl.newBuilder()
            .encodedPath("/.well-known/oauth-protected-resource$path")
            .query(null)
            .fragment(null)
            .build()
            .toString()
        candidates += pathInsert
        val root = serverUrl.newBuilder()
            .encodedPath("/.well-known/oauth-protected-resource")
            .query(null)
            .fragment(null)
            .build()
            .toString()
        if (root != pathInsert) candidates += root
        return candidates
    }

    private fun authorizationServerMetadataCandidates(issuer: String): List<String> {
        val parsed = issuer.trim().toHttpUrlOrNull()
            ?: throw McpException("Invalid authorization server URL: $issuer")
        val path = parsed.encodedPath.let { if (it == "/") "" else it.trimEnd('/') }
        val origin = parsed.newBuilder().encodedPath("/").query(null).fragment(null).build()
        return if (path.isNotEmpty()) {
            listOf(
                origin.newBuilder().encodedPath("/.well-known/oauth-authorization-server$path").build().toString(),
                origin.newBuilder().encodedPath("/.well-known/openid-configuration$path").build().toString(),
                origin.newBuilder().encodedPath("$path/.well-known/openid-configuration").build().toString()
            )
        } else {
            listOf(
                origin.newBuilder().encodedPath("/.well-known/oauth-authorization-server").build().toString(),
                origin.newBuilder().encodedPath("/.well-known/openid-configuration").build().toString()
            )
        }
    }

    private suspend fun discoverAuthorizationServer(
        client: OkHttpClient,
        config: McpServerConfig,
        issuer: String
    ): JsonObject? {
        for (candidate in authorizationServerMetadataCandidates(issuer)) {
            val body = try {
                fetchJson(client, config, candidate)
            } catch (_: Exception) {
                null
            }
            if (body != null &&
                body["authorization_endpoint"] is JsonPrimitive &&
                body["token_endpoint"] is JsonPrimitive
            ) {
                return body
            }
        }
        return null
    }

    private fun fetchJson(client: OkHttpClient, config: McpServerConfig, url: String): JsonObject {
        validateEndpoint(url, config.allowInsecureTls, "OAuth metadata URL")
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
        if (sameOrigin(url, config.url)) {
            config.headers.forEach { (key, value) ->
                if (key.isNotBlank() && !key.equals("accept", ignoreCase = true) &&
                    !key.equals("content-type", ignoreCase = true)
                ) {
                    builder.header(key.trim(), value)
                }
            }
        }
        val response = client.newCall(builder.build()).execute()
        response.use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw McpException("OAuth metadata request failed (HTTP ${res.code}) for $url")
            }
            return try {
                json.parseToJsonElement(body).jsonObject
            } catch (e: Exception) {
                throw McpException("Malformed OAuth metadata from $url")
            }
        }
    }

    private fun validateEndpoint(url: String, allowInsecure: Boolean, label: String) {
        val parsed = url.trim().toHttpUrlOrNull()
            ?: throw McpException("Invalid $label: $url")
        if (!allowInsecure && parsed.scheme != "https") {
            throw McpException("$label must use HTTPS unless insecure connections are enabled: $url")
        }
        if (parsed.scheme != "https" && parsed.scheme != "http") {
            throw McpException("$label must be an http or https URL: $url")
        }
    }

    private fun sameOrigin(first: String, second: String): Boolean {
        val a = first.trim().toHttpUrlOrNull() ?: return false
        val b = second.trim().toHttpUrlOrNull() ?: return false
        return a.scheme == b.scheme && a.host == b.host && a.port == b.port
    }

    private fun stringList(element: JsonElement?): List<String> =
        (element as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    private suspend fun requestToken(
        client: OkHttpClient,
        tokenEndpoint: String,
        form: FormBody.Builder,
        clientId: String,
        clientSecret: String,
        authMethod: String,
        previousRefreshToken: String?
    ): McpOAuthToken {
        val method = authMethod.ifBlank { if (clientSecret.isBlank()) "none" else "client_secret_post" }
        if (method == "none") {
            form.add("client_id", clientId)
        } else if (method == "client_secret_post") {
            form.add("client_id", clientId)
            form.add("client_secret", clientSecret)
        } else {
            form.add("client_id", clientId)
        }
        val builder = Request.Builder()
            .url(tokenEndpoint)
            .header("Accept", "application/json")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .post(form.build())
        if (method == "client_secret_basic") {
            val raw = "${urlEncode(clientId)}:${urlEncode(clientSecret)}"
            val encoded = Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.UTF_8))
            builder.header("Authorization", "Basic $encoded")
        }
        val response = try {
            client.newCall(builder.build()).execute()
        } catch (e: Exception) {
            throw McpException("OAuth token request failed: ${e.message}")
        }
        response.use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw McpException(oauthError(body, res.code))
            val parsed = try {
                json.parseToJsonElement(body).jsonObject
            } catch (_: Exception) {
                throw McpException("Malformed OAuth token response")
            }
            val accessToken = parsed["access_token"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: throw McpException("OAuth token response missing access_token")
            val expiresIn = parsed["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            val refresh = parsed["refresh_token"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: previousRefreshToken
            return McpOAuthToken(
                accessToken = accessToken,
                tokenType = parsed["token_type"]?.jsonPrimitive?.contentOrNull ?: "Bearer",
                refreshToken = refresh,
                expiresAtMillis = expiresIn?.let { System.currentTimeMillis() + it * 1000L },
                scope = parsed["scope"]?.jsonPrimitive?.contentOrNull
            )
        }
    }

    private fun oauthError(body: String, code: Int): String {
        return try {
            val obj = json.parseToJsonElement(body).jsonObject
            val error = obj["error"]?.jsonPrimitive?.contentOrNull
            val description = obj["error_description"]?.jsonPrimitive?.contentOrNull
            when {
                !error.isNullOrBlank() && !description.isNullOrBlank() -> "$error — $description"
                !error.isNullOrBlank() -> error
                else -> "HTTP $code"
            }
        } catch (_: Exception) {
            "HTTP $code: ${body.trim().take(200)}"
        }
    }

    private fun randomToken(bytes: Int): String {
        val data = ByteArray(bytes)
        SecureRandom().nextBytes(data)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    }

    private fun pkceChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
