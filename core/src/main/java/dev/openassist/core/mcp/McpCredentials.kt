package dev.openassist.core.mcp

import kotlinx.serialization.Serializable

/** Pluggable encrypted/plain storage for MCP OAuth state and tokens. */
interface McpCredentialStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

class InMemoryMcpCredentialStore : McpCredentialStore {
    private val values = mutableMapOf<String, String>()
    override fun get(key: String): String? = synchronized(values) { values[key] }
    override fun put(key: String, value: String) {
        synchronized(values) { values[key] = value }
    }
    override fun remove(key: String) {
        synchronized(values) { values.remove(key) }
    }
}

@Serializable
data class McpOAuthToken(
    val accessToken: String,
    val tokenType: String = "Bearer",
    val refreshToken: String? = null,
    val expiresAtMillis: Long? = null,
    val scope: String? = null
) {
    fun isExpired(nowMillis: Long = System.currentTimeMillis(), skewMillis: Long = 60_000): Boolean {
        val expires = expiresAtMillis ?: return false
        return expires <= nowMillis + skewMillis
    }
}

@Serializable
data class McpOAuthState(
    val clientId: String = "",
    val clientSecret: String = "",
    val tokenEndpoint: String = "",
    val tokenEndpointAuthMethod: String = "none",
    val resource: String = "",
    val redirectUri: String = "",
    val authorizationEndpoint: String = "",
    val registrationEndpoint: String = "",
    val issuer: String = "",
    val scopesSupported: List<String> = emptyList(),
    val scope: String? = null,
    val token: McpOAuthToken? = null
)

@Serializable
data class McpOAuthPending(
    val serverId: String,
    val state: String,
    val codeVerifier: String,
    val redirectUri: String,
    val tokenEndpoint: String,
    val clientId: String,
    val clientSecret: String,
    val tokenEndpointAuthMethod: String,
    val resource: String,
    val authorizationEndpoint: String,
    val registrationEndpoint: String = "",
    val issuer: String = "",
    val scopesSupported: List<String> = emptyList(),
    val scope: String? = null
)

