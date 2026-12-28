package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.provider.HttpClientFactory
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class McpException(message: String) : Exception(message)

data class McpTool(
    val name: String,
    val description: String,
    val inputSchemaJson: String,
    val title: String? = null
)

data class McpResource(
    val uri: String,
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val mimeType: String? = null
)

data class McpResourceTemplate(
    val uriTemplate: String,
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val mimeType: String? = null
)

data class McpPromptArgument(
    val name: String,
    val description: String? = null,
    val required: Boolean = false
)

data class McpPrompt(
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val arguments: List<McpPromptArgument> = emptyList()
)

data class McpServerDetails(
    val protocolVersion: String,
    val serverName: String,
    val serverTitle: String?,
    val serverVersion: String?,
    val instructions: String?,
    val capabilities: JsonObject,
    val tools: List<McpTool>,
    val resources: List<McpResource>,
    val resourceTemplates: List<McpResourceTemplate>,
    val prompts: List<McpPrompt>
)

/** Handlers for server-initiated MCP requests and notifications. */
data class McpClientHandlers(
    val roots: suspend () -> List<JsonObject> = { emptyList() },
    val sample: suspend (JsonObject) -> JsonObject? = { null },
    val elicit: suspend (JsonObject) -> JsonObject = {
        buildJsonObject { put("action", "decline") }
    },
    val onLog: (level: String, logger: String?, data: JsonElement?) -> Unit = { _, _, _ -> },
    val onListChanged: (serverId: String, kind: String) -> Unit = { _, _ -> }
)

/**
 * MCP client supporting protocol versions 2025-11-25, 2025-06-18, 2025-03-26
 * and 2024-11-05 over Streamable HTTP (with legacy HTTP+SSE fallback).
 * Includes OAuth 2.1 authorization, sessions, server-initiated request
 * handling, tools, resources, prompts, completion, logging and ping.
 */
class McpClient(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    private val credentials: McpCredentialStore = InMemoryMcpCredentialStore(),
    private val handlers: McpClientHandlers = McpClientHandlers(),
    private val toolCacheTtlMs: Long = DEFAULT_TOOL_CACHE_TTL_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val LATEST_PROTOCOL_VERSION = "2025-11-25"
        val SUPPORTED_PROTOCOL_VERSIONS = listOf(
            "2025-11-25",
            "2025-06-18",
            "2025-03-26",
            "2024-11-05"
        )
        const val MAX_PAGINATION_PAGES = 50
        const val DEFAULT_TOOL_CACHE_TTL_MS = 5 * 60 * 1000L
    }

    val oauth = McpOAuth(credentials, json)

    private data class ToolCacheKey(
        val id: String,
        val url: String,
        val headers: Map<String, String>,
        val clientId: String,
        val oauthScopes: String,
        val authorizationServer: String,
        val allowInsecureTls: Boolean
    ) {
        constructor(config: McpServerConfig) : this(
            id = config.id,
            url = config.url.trim(),
            headers = config.headers,
            clientId = config.clientId.trim(),
            oauthScopes = config.oauthScopes.trim(),
            authorizationServer = config.authorizationServer.trim(),
            allowInsecureTls = config.allowInsecureTls
        )
    }

    private data class ToolCacheEntry(
        val key: ToolCacheKey,
        val tools: List<McpTool>,
        val fetchedAtMs: Long
    )

    private val sessions = ConcurrentHashMap<String, Session>()
    private val mutexes = ConcurrentHashMap<String, Mutex>()
    private val toolCache = ConcurrentHashMap<String, ToolCacheEntry>()

    fun invalidateSession(serverId: String) {
        sessions.remove(serverId)?.close()
        toolCache.remove(serverId)
    }

    fun invalidateToolCache(serverId: String) {
        toolCache.remove(serverId)
    }

    fun clearToolCache() {
        toolCache.clear()
    }

    fun closeAllSessions() {
        sessions.values.forEach { runCatching { it.close() } }
        sessions.clear()
        toolCache.clear()
    }

    suspend fun beginAuthorization(
        config: McpServerConfig,
        redirectUri: String = McpOAuth.DEFAULT_REDIRECT_URI,
        extraScope: String? = null
    ): McpAuthorizationLaunch = oauth.beginAuthorization(config, redirectUri, extraScope)

    suspend fun completeAuthorization(
        config: McpServerConfig,
        redirectUri: String,
        callbackUri: String
    ): McpOAuthToken {
        val token = oauth.completeAuthorization(config, redirectUri, callbackUri)
        invalidateSession(config.id)
        return token
    }

    fun signOut(serverId: String) {
        oauth.clearState(serverId)
        invalidateSession(serverId)
    }

    suspend fun listTools(
        config: McpServerConfig,
        forceRefresh: Boolean = false
    ): List<McpTool> {
        val key = ToolCacheKey(config)
        val cached = toolCache[config.id]
        val now = nowMs()
        if (!forceRefresh && cached != null && cached.key == key && toolCacheTtlMs > 0 &&
            now - cached.fetchedAtMs <= toolCacheTtlMs
        ) {
            return cached.tools
        }
        return try {
            val tools = withSession(config) { session -> fetchTools(session) }
            toolCache[config.id] = ToolCacheEntry(key = key, tools = tools, fetchedAtMs = nowMs())
            tools
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!forceRefresh && cached != null && cached.key == key) {
                cached.tools
            } else {
                throw e
            }
        }
    }

    suspend fun listResources(config: McpServerConfig): List<McpResource> =
        withSession(config) { session -> fetchResources(session) }

    suspend fun listResourceTemplates(config: McpServerConfig): List<McpResourceTemplate> =
        withSession(config) { session -> fetchResourceTemplates(session) }

    suspend fun listPrompts(config: McpServerConfig): List<McpPrompt> =
        withSession(config) { session -> fetchPrompts(session) }

    suspend fun callTool(
        config: McpServerConfig,
        toolName: String,
        argumentsJson: String
    ): String = withSession(config) { session ->
        val arguments = try {
            json.parseToJsonElement(argumentsJson.ifBlank { "{}" }) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: JsonObject(emptyMap())
        val params = buildJsonObject {
            put("name", toolName)
            put("arguments", arguments)
        }
        val result = session.rpc("tools/call", params)
        formatToolResult(result)
    }

    suspend fun readResource(config: McpServerConfig, uri: String): String =
        withSession(config) { session ->
            val result = session.rpc("resources/read", buildJsonObject { put("uri", uri) })
            formatResourceContents(result)
        }

    suspend fun subscribeResource(config: McpServerConfig, uri: String) {
        withSession(config) { session ->
            session.rpc("resources/subscribe", buildJsonObject { put("uri", uri) })
        }
    }

    suspend fun unsubscribeResource(config: McpServerConfig, uri: String) {
        withSession(config) { session ->
            session.rpc("resources/unsubscribe", buildJsonObject { put("uri", uri) })
        }
    }

    suspend fun getPrompt(
        config: McpServerConfig,
        name: String,
        arguments: Map<String, String> = emptyMap()
    ): String = withSession(config) { session ->
        val params = buildJsonObject {
            put("name", name)
            if (arguments.isNotEmpty()) {
                put("arguments", buildJsonObject {
                    arguments.forEach { (key, value) -> put(key, value) }
                })
            }
        }
        val result = session.rpc("prompts/get", params)
        formatPromptResult(result)
    }

    suspend fun complete(
        config: McpServerConfig,
        ref: JsonObject,
        argumentName: String,
        argumentValue: String,
        contextArguments: Map<String, String> = emptyMap()
    ): List<String> = withSession(config) { session ->
        val params = buildJsonObject {
            put("ref", ref)
            put("argument", buildJsonObject {
                put("name", argumentName)
                put("value", argumentValue)
            })
            if (contextArguments.isNotEmpty()) {
                put("context", buildJsonObject {
                    put("arguments", buildJsonObject {
                        contextArguments.forEach { (key, value) -> put(key, value) }
                    })
                })
            }
        }
        val result = session.rpc("completion/complete", params) as? JsonObject
        val completion = result?.get("completion") as? JsonObject
        (completion?.get("values") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
    }

    suspend fun ping(config: McpServerConfig) {
        withSession(config) { session -> session.rpc("ping", JsonObject(emptyMap())) }
    }

    suspend fun setLoggingLevel(config: McpServerConfig, level: String) {
        withSession(config) { session ->
            session.rpc("logging/setLevel", buildJsonObject { put("level", level) })
        }
    }

    suspend fun describeServer(config: McpServerConfig): McpServerDetails =
        withSession(config) { session ->
            val info = session.serverInfo ?: JsonObject(emptyMap())
            val tools = try {
                fetchTools(session)
            } catch (e: McpAuthRequiredException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val resources = try {
                fetchResources(session)
            } catch (e: McpAuthRequiredException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val templates = try {
                fetchResourceTemplates(session)
            } catch (e: McpAuthRequiredException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val prompts = try {
                fetchPrompts(session)
            } catch (e: McpAuthRequiredException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            McpServerDetails(
                protocolVersion = session.protocolVersion,
                serverName = info["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                serverTitle = info["title"]?.jsonPrimitive?.contentOrNull,
                serverVersion = info["version"]?.jsonPrimitive?.contentOrNull,
                instructions = session.instructions,
                capabilities = session.serverCapabilities,
                tools = tools,
                resources = resources,
                resourceTemplates = templates,
                prompts = prompts
            )
        }

    private suspend fun <T> withSession(
        config: McpServerConfig,
        block: suspend (Session) -> T
    ): T = withContext(Dispatchers.IO) {
        val mutex = mutexes.computeIfAbsent(config.id) { Mutex() }
        mutex.withLock {
            var session = sessions[config.id]
            if (session != null && session.config != config) {
                session.close()
                sessions.remove(config.id)
                session = null
            }
            if (session == null) {
                session = HttpSession(config, json, oauth, handlers)
                sessions[config.id] = session
            }
            session.ensureInitialized()
            try {
                block(session)
            } catch (e: SessionExpiredException) {
                session.reset()
                session.ensureInitialized()
                block(session)
            }
        }
    }

    private suspend fun fetchTools(session: Session): List<McpTool> {
        val items = paginate(session, "tools/list", "tools")
        return items.mapNotNull { obj ->
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            McpTool(
                name = name,
                description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                inputSchemaJson = obj["inputSchema"]?.toString()?.takeIf { it.isNotBlank() } ?: "{}",
                title = obj["title"]?.jsonPrimitive?.contentOrNull
            )
        }
    }

    private suspend fun fetchResources(session: Session): List<McpResource> =
        paginate(session, "resources/list", "resources").mapNotNull { obj ->
            val uri = obj["uri"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            McpResource(
                uri = uri,
                name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                title = obj["title"]?.jsonPrimitive?.contentOrNull,
                description = obj["description"]?.jsonPrimitive?.contentOrNull,
                mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull
            )
        }

    private suspend fun fetchResourceTemplates(session: Session): List<McpResourceTemplate> =
        paginate(session, "resources/templates/list", "resourceTemplates").mapNotNull { obj ->
            val template = obj["uriTemplate"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            McpResourceTemplate(
                uriTemplate = template,
                name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                title = obj["title"]?.jsonPrimitive?.contentOrNull,
                description = obj["description"]?.jsonPrimitive?.contentOrNull,
                mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull
            )
        }

    private suspend fun fetchPrompts(session: Session): List<McpPrompt> =
        paginate(session, "prompts/list", "prompts").mapNotNull { obj ->
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val arguments = (obj["arguments"] as? JsonArray)?.mapNotNull { element ->
                val arg = element as? JsonObject ?: return@mapNotNull null
                val argName = arg["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                McpPromptArgument(
                    name = argName,
                    description = arg["description"]?.jsonPrimitive?.contentOrNull,
                    required = arg["required"]?.jsonPrimitive?.booleanOrNull == true
                )
            }.orEmpty()
            McpPrompt(
                name = name,
                title = obj["title"]?.jsonPrimitive?.contentOrNull,
                description = obj["description"]?.jsonPrimitive?.contentOrNull,
                arguments = arguments
            )
        }

    private suspend fun paginate(session: Session, method: String, arrayKey: String): List<JsonObject> {
        val results = mutableListOf<JsonObject>()
        var cursor: String? = null
        var page = 0
        do {
            val params = buildJsonObject {
                if (cursor != null) put("cursor", cursor)
            }
            val result = session.rpc(method, params) as? JsonObject
            val array = result?.get(arrayKey) as? JsonArray ?: JsonArray(emptyList())
            array.forEach { element -> (element as? JsonObject)?.let { results += it } }
            cursor = result?.get("nextCursor")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            page++
        } while (cursor != null && page < MAX_PAGINATION_PAGES)
        return results
    }

    private fun formatToolResult(result: JsonElement?): String {
        if (result == null || result is JsonNull) return "{}"
        val obj = result as? JsonObject ?: return result.toString()
        val isError = obj["isError"]?.jsonPrimitive?.booleanOrNull == true
        val content = obj["content"] as? JsonArray
        val text = buildString {
            content?.forEach { item ->
                val entry = item as? JsonObject ?: return@forEach
                appendContent(entry)
            }
        }
        val structured = obj["structuredContent"]
        val body = when {
            text.isNotBlank() -> text
            structured != null && structured !is JsonNull -> structured.toString()
            else -> result.toString()
        }
        return if (isError) "Error: $body" else body
    }

    private fun StringBuilder.appendContent(entry: JsonObject) {
        val line = contentLine(entry)
        if (line.isBlank()) return
        if (isNotEmpty()) append('\n')
        append(line)
    }

    private fun contentLine(entry: JsonObject): String {
        val type = entry["type"]?.jsonPrimitive?.contentOrNull
        return when (type) {
            "text" -> entry["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            "image" -> {
                val mime = entry["mimeType"]?.jsonPrimitive?.contentOrNull ?: "image"
                val data = entry["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
                "[image $mime, ${data.length} base64 chars]"
            }
            "audio" -> {
                val mime = entry["mimeType"]?.jsonPrimitive?.contentOrNull ?: "audio"
                val data = entry["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
                "[audio $mime, ${data.length} base64 chars]"
            }
            "resource_link" -> {
                val name = entry["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val uri = entry["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val desc = entry["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                "Resource link: $name <$uri>" + if (desc.isNotBlank()) " — $desc" else ""
            }
            "resource" -> {
                val resource = entry["resource"] as? JsonObject
                val uri = resource?.get("uri")?.jsonPrimitive?.contentOrNull.orEmpty()
                val mime = resource?.get("mimeType")?.jsonPrimitive?.contentOrNull
                val resourceText = resource?.get("text")?.jsonPrimitive?.contentOrNull
                val blob = resource?.get("blob")?.jsonPrimitive?.contentOrNull
                when {
                    resourceText != null -> resourceText
                    blob != null -> "[embedded $mime resource $uri, ${blob.length} base64 chars]"
                    else -> "[embedded resource $uri]"
                }
            }
            null -> ""
            else -> entry.toString()
        }
    }

    private fun formatResourceContents(result: JsonElement?): String {
        val contents = (result as? JsonObject)?.get("contents") as? JsonArray
            ?: return result?.toString() ?: ""
        return contents.joinToString("\n\n") { element ->
            val obj = element as? JsonObject ?: return@joinToString element.toString()
            val uri = obj["uri"]?.jsonPrimitive?.contentOrNull
            val mime = obj["mimeType"]?.jsonPrimitive?.contentOrNull
            val text = obj["text"]?.jsonPrimitive?.contentOrNull
            val blob = obj["blob"]?.jsonPrimitive?.contentOrNull
            when {
                text != null -> text
                blob != null -> "[binary resource $uri ($mime), ${blob.length} base64 chars]"
                else -> obj.toString()
            }
        }
    }

    private fun formatPromptResult(result: JsonElement?): String {
        val obj = result as? JsonObject ?: return result?.toString() ?: ""
        val messages = obj["messages"] as? JsonArray
            ?: return result.toString()
        val description = obj["description"]?.jsonPrimitive?.contentOrNull
        return buildString {
            if (!description.isNullOrBlank()) {
                append(description)
                append("\n\n")
            }
            messages.forEach { msg ->
                val entry = msg as? JsonObject ?: return@forEach
                val role = entry["role"]?.jsonPrimitive?.contentOrNull ?: "user"
                val content = entry["content"]
                val contentObj = content as? JsonObject
                append(role)
                append(": ")
                if (contentObj != null) {
                    append(contentLine(contentObj))
                } else {
                    append(content?.toString().orEmpty())
                }
                append('\n')
            }
        }.trim()
    }

    private abstract inner class BaseSession(
        override val config: McpServerConfig
    ) : Session {
        private val idCounter = AtomicInteger(0)
        override var initialized: Boolean = false
        override var protocolVersion: String = LATEST_PROTOCOL_VERSION
        override var serverCapabilities: JsonObject = JsonObject(emptyMap())
        override var serverInfo: JsonObject? = null
        override var instructions: String? = null

        protected fun nextId(): Int {
            if (idCounter.get() == 0) idCounter.set(1)
            return idCounter.incrementAndGet() - 1
        }

        override suspend fun ensureInitialized() {
            if (initialized) return
            val params = buildJsonObject {
                put("protocolVersion", LATEST_PROTOCOL_VERSION)
                put("capabilities", buildJsonObject {
                    putJsonObject("roots") { put("listChanged", false) }
                    putJsonObject("sampling") {}
                    putJsonObject("elicitation") {}
                })
                put("clientInfo", buildJsonObject {
                    put("name", "OpenAssist")
                    put("title", "OpenAssist")
                    put("version", "0.1.0")
                })
            }
            val initId = nextId()
            val result = sendRequest("initialize", params, initId) as? JsonObject
                ?: throw McpException("MCP initialize returned an empty result")
            val negotiated = result["protocolVersion"]?.jsonPrimitive?.contentOrNull
                ?: throw McpException("MCP initialize response missing protocolVersion")
            if (negotiated !in SUPPORTED_PROTOCOL_VERSIONS) {
                throw McpException(
                    "Server negotiated unsupported MCP protocol version: $negotiated"
                )
            }
            protocolVersion = negotiated
            serverCapabilities = result["capabilities"] as? JsonObject ?: JsonObject(emptyMap())
            serverInfo = result["serverInfo"] as? JsonObject
            instructions = result["instructions"]?.jsonPrimitive?.contentOrNull
            initialized = true
            try {
                sendNotification("notifications/initialized", null)
            } catch (e: Exception) {
                initialized = false
                throw e
            }
        }

        override suspend fun rpc(method: String, params: JsonObject): JsonElement? {
            ensureInitialized()
            val id = nextId()
            return sendRequest(method, params, id)
        }

        override suspend fun notify(method: String, params: JsonObject?) {
            sendNotification(method, params)
        }

        protected abstract suspend fun sendRequest(
            method: String,
            params: JsonObject,
            id: Int
        ): JsonElement?

        protected abstract suspend fun sendNotification(
            method: String,
            params: JsonObject?
        )

        protected abstract suspend fun sendResponse(response: JsonObject)

        protected fun parseRpcResponse(body: JsonObject, expectedId: Int?): JsonObject? {
            val id = body["id"]?.jsonPrimitive?.intOrNull
            if (expectedId != null && id != null && id != expectedId) return null
            val error = body["error"]?.takeIf { it !is JsonNull }
            if (error != null) {
                val errorObj = error as? JsonObject
                val code = errorObj?.get("code")?.jsonPrimitive?.intOrNull
                val message = errorObj?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: error.toString()
                if (code == -32601) {
                    throw McpException("MCP method not found: $message")
                }
                throw McpException("MCP error: $message")
            }
            return body
        }

        protected fun extractResult(body: JsonObject, expectedId: Int): JsonElement? {
            val response = parseRpcResponse(body, expectedId)
            return response?.get("result")
        }

        protected suspend fun handleMessage(message: JsonObject, expectedResponseId: Int?): JsonObject? {
            val method = message["method"]?.jsonPrimitive?.contentOrNull
            val id = message["id"]
            if (method != null) {
                if (id != null && id !is JsonNull) {
                    val response = handleServerRequest(message)
                    runCatching { sendResponse(response) }
                } else {
                    handleNotification(message, method)
                }
                return null
            }
            val responseId = id?.jsonPrimitive?.intOrNull
            if (expectedResponseId == null || responseId == expectedResponseId) return message
            return null
        }

        private suspend fun handleServerRequest(message: JsonObject): JsonObject {
            val id = message["id"] ?: JsonNull
            val method = message["method"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
            return try {
                val result: JsonElement = when (method) {
                    "ping" -> JsonObject(emptyMap())
                    "roots/list" -> buildJsonObject {
                        put("roots", buildJsonArray {
                            handlers.roots().forEach { add(it) }
                        })
                    }
                    "sampling/createMessage" -> {
                        handlers.sample(params) ?: throw McpException("Sampling is not supported")
                    }
                    "elicitation/create" -> handlers.elicit(params)
                    else -> throw McpException("Method not found: $method")
                }
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("result", result)
                }
            } catch (e: Exception) {
                val code = if (method !in setOf(
                        "ping", "roots/list", "sampling/createMessage", "elicitation/create"
                    )
                ) -32601 else -32603
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("error", buildJsonObject {
                        put("code", code)
                        put("message", e.message ?: "Server request failed")
                    })
                }
            }
        }

        private fun handleNotification(message: JsonObject, method: String) {
            when (method) {
                "notifications/message" -> {
                    val params = message["params"] as? JsonObject
                    handlers.onLog(
                        params?.get("level")?.jsonPrimitive?.contentOrNull ?: "info",
                        params?.get("logger")?.jsonPrimitive?.contentOrNull,
                        params?.get("data")
                    )
                }
                "notifications/tools/list_changed" -> handlers.onListChanged(config.id, "tools")
                "notifications/resources/list_changed" -> handlers.onListChanged(config.id, "resources")
                "notifications/prompts/list_changed" -> handlers.onListChanged(config.id, "prompts")
                else -> Unit
            }
        }
    }

    private interface Session {
        val config: McpServerConfig
        var initialized: Boolean
        var protocolVersion: String
        var serverCapabilities: JsonObject
        var serverInfo: JsonObject?
        var instructions: String?
        suspend fun ensureInitialized()
        suspend fun rpc(method: String, params: JsonObject): JsonElement?
        suspend fun notify(method: String, params: JsonObject?)
        fun reset()
        fun close()
    }

    private class SessionExpiredException(message: String) : Exception(message)
    private class McpHttpStatusException(val code: Int, val body: String) :
        Exception("HTTP $code: ${body.trim().take(300)}")

    private inner class HttpSession(
        config: McpServerConfig,
        private val json: Json,
        private val oauth: McpOAuth,
        private val handlers: McpClientHandlers
    ) : BaseSession(config) {
        private val httpClient: OkHttpClient =
            HttpClientFactory.buildForUrl(config.url.trim(), config.allowInsecureTls)
        private val jsonMedia = "application/json; charset=utf-8".toMediaType()
        private var sessionId: String? = null
        private var legacy: LegacyConnection? = null
        private var legacyMode = false
        private var pendingInitializeBody: JsonObject? = null
        private var pendingInitializeId: Int = 1
        private val legacyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        override fun reset() {
            shutdownLegacy()
            legacyMode = false
            legacy = null
            sessionId = null
            initialized = false
            protocolVersion = LATEST_PROTOCOL_VERSION
            serverCapabilities = JsonObject(emptyMap())
            serverInfo = null
            instructions = null
        }

        override fun close() {
            val sid = sessionId
            if (!legacyMode && !sid.isNullOrBlank()) {
                runCatching {
                    val builder = Request.Builder()
                        .url(config.url.trim())
                        .delete()
                        .header("Mcp-Session-Id", sid)
                        .header("Mcp-Protocol-Version", protocolVersion)
                    config.headers.forEach { (key, value) ->
                        if (key.isNotBlank() && !key.equals("accept", ignoreCase = true) &&
                            !key.equals("content-type", ignoreCase = true)
                        ) {
                            builder.header(key.trim(), value)
                        }
                    }
                    val hasManualAuth = config.headers.keys.any {
                        it.equals("Authorization", ignoreCase = true)
                    }
                    if (!hasManualAuth) {
                        oauth.getState(config.id)?.token?.accessToken?.let {
                            builder.header("Authorization", "Bearer $it")
                        }
                    }
                    httpClient.newCall(builder.build()).enqueue(object : okhttp3.Callback {
                        override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = Unit
                        override fun onResponse(call: okhttp3.Call, response: Response) {
                            response.close()
                        }
                    })
                }
            }
            reset()
            legacyScope.cancel()
        }

        override suspend fun sendRequest(
            method: String,
            params: JsonObject,
            id: Int
        ): JsonElement? {
            val payload = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                if (params.isNotEmpty() || method == "initialize") put("params", params)
            }
            return try {
                if (legacyMode) {
                    val response = legacyRequest(payload, id)
                    extractResult(response, id)
                } else {
                    val response = postStreamableRequest(payload, id)
                    extractResult(response, id)
                }
            } catch (e: McpHttpStatusException) {
                if (!initialized && !legacyMode && method == "initialize" &&
                    e.code in setOf(400, 404, 405)
                ) {
                    startLegacy()
                    val response = legacyRequest(payload, id)
                    extractResult(response, id)
                } else if (e.code == 404 && sessionId != null) {
                    throw SessionExpiredException("MCP session expired (HTTP 404)")
                } else {
                    throw McpException(e.message ?: "MCP request failed")
                }
            }
        }

        override suspend fun sendNotification(method: String, params: JsonObject?) {
            val payload = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                if (params != null) put("params", params)
            }
            if (legacyMode) {
                legacyNotify(payload)
            } else {
                postStreamableNotification(payload)
            }
        }

        override suspend fun sendResponse(response: JsonObject) {
            if (legacyMode) {
                legacyNotify(response)
            } else {
                postStreamableNotification(response)
            }
        }

        private suspend fun postStreamableRequest(payload: JsonObject, requestId: Int): JsonObject {
            val builder = Request.Builder()
                .url(config.url.trim())
                .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(jsonMedia))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json")
            applyMcpHeaders(builder, includeSession = true)
            return authenticatedCall(builder) { response ->
                if (response.code == 404 && sessionId != null) {
                    throw SessionExpiredException("MCP session expired (HTTP 404)")
                }
                if (!response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    throw McpHttpStatusException(response.code, body)
                }
                response.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sessionId = it }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/event-stream")) {
                    readSseUntilResponse(response, requestId)
                } else {
                    val text = response.body?.string().orEmpty()
                    if (text.isBlank()) throw McpException("MCP server returned an empty response")
                    val messages = parseMessages(text)
                    var matched: JsonObject? = null
                    for (message in messages) {
                        val result = handleMessage(message, requestId)
                        if (result != null) matched = result
                    }
                    matched ?: throw McpException("MCP response did not match request id $requestId")
                }
            }
        }

        private suspend fun postStreamableNotification(payload: JsonObject) {
            val builder = Request.Builder()
                .url(config.url.trim())
                .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(jsonMedia))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json")
            applyMcpHeaders(builder, includeSession = true)
            authenticatedCall(builder) { response ->
                if (!response.isSuccessful) {
                    val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                    throw McpHttpStatusException(response.code, body)
                }
                runCatching { response.body?.string() }
            }
        }

        private fun applyMcpHeaders(builder: Request.Builder, includeSession: Boolean) {
            config.headers.forEach { (key, value) ->
                if (key.isNotBlank() && !key.equals("accept", ignoreCase = true) &&
                    !key.equals("content-type", ignoreCase = true)
                ) {
                    builder.header(key.trim(), value)
                }
            }
            if (includeSession && !sessionId.isNullOrBlank()) {
                builder.header("Mcp-Session-Id", sessionId!!)
            }
            if (initialized) {
                builder.header("Mcp-Protocol-Version", protocolVersion)
            }
        }

        private suspend fun <T> authenticatedCall(
            builder: Request.Builder,
            read: suspend (Response) -> T
        ): T {
            var attempt = 0
            var forceRefresh = false
            while (true) {
                val attemptBuilder = builder.build().newBuilder()
                val manualAuth = config.headers.keys.any { it.equals("Authorization", ignoreCase = true) }
                val usingOAuth = if (!manualAuth) {
                    val token = oauth.getToken(config, forceRefresh)
                    if (token != null) {
                        attemptBuilder.header("Authorization", "Bearer ${token.accessToken}")
                        true
                    } else false
                } else false
                val call = httpClient.newCall(attemptBuilder.build())
                val handle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                    if (cause != null) runCatching { call.cancel() }
                }
                try {
                    currentCoroutineContext().ensureActive()
                    val response = call.execute()
                    try {
                        if (response.code == 401) {
                            val challenge = parseWwwAuthenticate(response.headers.values("WWW-Authenticate"))
                            if (attempt == 0 && usingOAuth &&
                                oauth.getState(config.id)?.token?.refreshToken != null
                            ) {
                                try {
                                    val refreshed = oauth.getToken(config, forceRefresh = true)
                                    if (refreshed != null) {
                                        attempt++
                                        continue
                                    }
                                } catch (e: McpAuthRequiredException) {
                                    throw McpAuthRequiredException(
                                        e.message ?: "Authorization required",
                                        challenge["resource_metadata"],
                                        challenge["scope"]
                                    )
                                }
                            }
                            throw McpAuthRequiredException(
                                "MCP authorization required (HTTP 401)",
                                resourceMetadataUrl = challenge["resource_metadata"],
                                requiredScope = challenge["scope"]
                            )
                        }
                        if (response.code == 403) {
                            val challenge = parseWwwAuthenticate(response.headers.values("WWW-Authenticate"))
                            if (challenge["error"] == "insufficient_scope" || !challenge["scope"].isNullOrBlank()) {
                                throw McpAuthRequiredException(
                                    "MCP server requires additional permissions" +
                                        if (!challenge["scope"].isNullOrBlank()) ": ${challenge["scope"]}" else "",
                                    resourceMetadataUrl = challenge["resource_metadata"],
                                    requiredScope = challenge["scope"]
                                )
                            }
                        }
                        return read(response)
                    } finally {
                        response.close()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: McpException) {
                    throw e
                } catch (e: IOException) {
                    if (!currentCoroutineContext().isActive) throw CancellationException("Canceled", e)
                    throw McpException(e.message ?: "MCP network error")
                } finally {
                    handle.dispose()
                }
            }
        }

        private fun parseWwwAuthenticate(headers: List<String>): Map<String, String> {
            val result = mutableMapOf<String, String>()
            headers.forEach { header ->
                val bearerIndex = header.indexOf("Bearer", ignoreCase = true)
                val section = if (bearerIndex >= 0) header.substring(bearerIndex) else header
                Regex("""([A-Za-z0-9_-]+)\s*=\s*"((?:\\.|[^"])*)"""")
                    .findAll(section)
                    .forEach { match ->
                        result[match.groupValues[1].lowercase()] =
                            match.groupValues[2].replace("\\\"", "\"").replace("\\\\", "\\")
                    }
                Regex("""([A-Za-z0-9_-]+)\s*=\s*([^\s,]+)""")
                    .findAll(section)
                    .forEach { match ->
                        val key = match.groupValues[1].lowercase()
                        if (key !in result) result[key] = match.groupValues[2].trim('"')
                    }
            }
            return result
        }

        private suspend fun readSseUntilResponse(response: Response, expectedId: Int): JsonObject {
            val result = readSseStream(response, expectedId, initialEventId = null, resumeAttempts = 0)
            if (result != null) return result
            throw McpException("MCP server closed the stream without a response")
        }

        private suspend fun readSseStream(
            response: Response,
            expectedId: Int?,
            initialEventId: String?,
            resumeAttempts: Int
        ): JsonObject? {
            val source = response.body?.source() ?: throw McpException("Empty MCP response body")
            var lastEventId = initialEventId
            var retryMillis: Long? = null
            val data = StringBuilder()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                if (line.startsWith(":")) continue
                if (line.startsWith("id:")) {
                    val id = line.removePrefix("id:").trimStart()
                    if (id.isNotEmpty()) lastEventId = id
                    continue
                }
                if (line.startsWith("retry:")) {
                    retryMillis = line.removePrefix("retry:").trim().toLongOrNull()
                    continue
                }
                if (line.startsWith("event:")) continue
                if (line.isBlank()) {
                    if (data.isNotEmpty()) {
                        val payload = data.toString()
                        data.setLength(0)
                        val messages = parseMessages(payload)
                        for (message in messages) {
                            val result = handleMessage(message, expectedId)
                            if (result != null) return result
                        }
                    }
                    continue
                }
                if (line.startsWith("data:")) {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").trimStart())
                }
            }
            if (data.isNotEmpty()) {
                for (message in parseMessages(data.toString())) {
                    val result = handleMessage(message, expectedId)
                    if (result != null) return result
                }
            }
            if (expectedId != null && lastEventId != null && resumeAttempts < 3) {
                retryMillis?.let { if (it > 0) delay(it.coerceAtMost(5_000)) }
                return resumeSse(expectedId, lastEventId, resumeAttempts + 1)
            }
            return null
        }

        private suspend fun resumeSse(
            expectedId: Int,
            lastEventId: String,
            resumeAttempts: Int
        ): JsonObject? {
            val builder = Request.Builder()
                .url(config.url.trim())
                .get()
                .header("Accept", "text/event-stream")
                .header("Last-Event-ID", lastEventId)
            applyMcpHeaders(builder, includeSession = true)
            return authenticatedCall(builder) { response ->
                if (!response.isSuccessful) {
                    throw McpException("MCP stream resumption failed (HTTP ${response.code})")
                }
                readSseStream(response, expectedId, lastEventId, resumeAttempts)
            }
        }

        private fun parseMessages(text: String): List<JsonObject> {
            val element = try {
                json.parseToJsonElement(text)
            } catch (_: Exception) {
                return emptyList()
            }
            return when (element) {
                is JsonObject -> listOf(element)
                is JsonArray -> element.mapNotNull { it as? JsonObject }
                else -> emptyList()
            }
        }

        private suspend fun openRawSse(builder: Request.Builder): Response {
            var attempt = 0
            var forceRefresh = false
            while (true) {
                val attemptBuilder = builder.build().newBuilder()
                val manualAuth = config.headers.keys.any { it.equals("Authorization", ignoreCase = true) }
                val usingOAuth = if (!manualAuth) {
                    val token = oauth.getToken(config, forceRefresh)
                    if (token != null) {
                        attemptBuilder.header("Authorization", "Bearer ${token.accessToken}")
                        true
                    } else false
                } else false
                val response = try {
                    httpClient.newCall(attemptBuilder.build()).execute()
                } catch (e: IOException) {
                    throw McpException(e.message ?: "MCP network error")
                }
                if (response.code == 401) {
                    val challenge = parseWwwAuthenticate(response.headers.values("WWW-Authenticate"))
                    response.close()
                    if (attempt == 0 && usingOAuth &&
                        oauth.getState(config.id)?.token?.refreshToken != null
                    ) {
                        try {
                            if (oauth.getToken(config, forceRefresh = true) != null) {
                                attempt++
                                continue
                            }
                        } catch (e: McpAuthRequiredException) {
                            throw McpAuthRequiredException(
                                e.message ?: "Authorization required",
                                challenge["resource_metadata"],
                                challenge["scope"]
                            )
                        }
                    }
                    throw McpAuthRequiredException(
                        "MCP authorization required (HTTP 401)",
                        challenge["resource_metadata"],
                        challenge["scope"]
                    )
                }
                if (response.code == 403) {
                    val challenge = parseWwwAuthenticate(response.headers.values("WWW-Authenticate"))
                    response.close()
                    throw McpAuthRequiredException(
                        "MCP server requires additional permissions" +
                            if (!challenge["scope"].isNullOrBlank()) ": ${challenge["scope"]}" else "",
                        challenge["resource_metadata"],
                        challenge["scope"]
                    )
                }
                return response
            }
        }

        private suspend fun startLegacy() {
            if (legacy != null) return
            val builder = Request.Builder()
                .url(config.url.trim())
                .get()
                .header("Accept", "text/event-stream")
            applyMcpHeaders(builder, includeSession = false)
            val streamResponse = openRawSse(builder)
            if (!streamResponse.isSuccessful) {
                streamResponse.close()
                throw McpException("Legacy MCP SSE endpoint failed (HTTP ${streamResponse.code})")
            }
            val contentType = streamResponse.header("Content-Type").orEmpty().lowercase()
            if (!contentType.contains("text/event-stream")) {
                streamResponse.close()
                throw McpException("Legacy MCP endpoint did not return an SSE stream")
            }
            val endpoint = readLegacyEndpoint(streamResponse)
            val base = config.url.trim().toHttpUrlOrNull()
                ?: throw McpException("Invalid MCP server URL")
            val resolved = base.resolve(endpoint)
                ?: throw McpException("Invalid legacy MCP endpoint event: $endpoint")
            if (!sameOrigin(resolved, base)) {
                throw McpException("Legacy MCP endpoint must be on the same origin as the configured server")
            }
            val endpointUrl = resolved.toString()
            legacyMode = true
            val connection = LegacyConnection(endpointUrl, streamResponse)
            legacy = connection
            legacyScope.launch { readLegacyLoop(connection) }
        }

        private fun sameOrigin(first: okhttp3.HttpUrl, second: okhttp3.HttpUrl): Boolean =
            first.scheme == second.scheme && first.host == second.host && first.port == second.port

        private fun readLegacyEndpoint(response: Response): String {
            val source = response.body?.source() ?: throw McpException("Empty legacy SSE response")
            var eventName: String? = null
            val data = StringBuilder()
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.startsWith(":")) continue
                if (line.startsWith("event:")) {
                    eventName = line.removePrefix("event:").trim()
                    continue
                }
                if (line.startsWith("data:")) {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").trimStart())
                    continue
                }
                if (line.isBlank()) {
                    if (eventName == "endpoint") {
                        val endpoint = data.toString().trim()
                        if (endpoint.isNotBlank()) return endpoint
                    }
                    eventName = null
                    data.setLength(0)
                }
            }
            if (eventName == "endpoint" && data.isNotBlank()) return data.toString().trim()
            throw McpException("Legacy MCP SSE stream did not send an endpoint event")
        }

        private suspend fun readLegacyLoop(connection: LegacyConnection) {
            val response = connection.streamResponse
            try {
                val source = response.body?.source() ?: return
                var eventName: String? = null
                val data = StringBuilder()
                while (currentCoroutineContext().isActive) {
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith(":")) continue
                    if (line.startsWith("event:")) {
                        eventName = line.removePrefix("event:").trim()
                        continue
                    }
                    if (line.startsWith("data:")) {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.removePrefix("data:").trimStart())
                        continue
                    }
                    if (line.isBlank()) {
                        val payload = data.toString()
                        val name = eventName
                        data.setLength(0)
                        eventName = null
                        if (payload.isNotEmpty() && (name == null || name == "message")) {
                            handleLegacyPayload(connection, payload)
                        }
                    }
                }
            } catch (_: Exception) {
                // stream closed; fail pending requests below
            } finally {
                runCatching { response.close() }
                connection.failAll(McpException("Legacy MCP SSE stream closed"))
            }
        }

        private suspend fun handleLegacyPayload(connection: LegacyConnection, payload: String) {
            for (message in parseMessages(payload)) {
                val id = message["id"]?.jsonPrimitive?.intOrNull
                val isResponse = message["method"] == null && id != null
                if (isResponse) {
                    connection.complete(id, message)
                } else {
                    val method = message["method"]?.jsonPrimitive?.contentOrNull
                    if (method != null) {
                        val msgId = message["id"]
                        if (msgId != null && msgId !is JsonNull) {
                            runCatching { sendResponse(handleServerRequestPublic(message)) }
                        } else {
                            handleNotificationPublic(message, method)
                        }
                    }
                }
            }
        }

        private suspend fun handleServerRequestPublic(message: JsonObject): JsonObject =
            serverRequest(message)

        private fun handleNotificationPublic(message: JsonObject, method: String) {
            serverNotification(message, method)
        }

        private suspend fun legacyRequest(payload: JsonObject, id: Int): JsonObject {
            val connection = legacy ?: throw McpException("Legacy MCP connection is not active")
            val deferred = connection.register(id)
            legacyPost(payload)
            return try {
                withTimeout(120_000) { deferred.await() }
            } catch (e: McpException) {
                connection.pending.remove(id)
                throw e
            } catch (e: Exception) {
                connection.pending.remove(id)
                throw McpException("Timed out waiting for legacy MCP response")
            }
        }

        private suspend fun legacyNotify(payload: JsonObject) {
            legacyPost(payload)
        }

        private suspend fun legacyPost(payload: JsonObject) {
            val endpoint = legacy?.endpointUrl ?: config.url.trim()
            val builder = Request.Builder()
                .url(endpoint)
                .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(jsonMedia))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
            authenticatedCall(builder) { res ->
                if (!res.isSuccessful) {
                    val body = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                    throw McpException("Legacy MCP POST failed (HTTP ${res.code}): ${body.take(200)}")
                }
                runCatching { res.body?.string() }
            }
        }

        private fun shutdownLegacy() {
            legacy?.close()
            legacy = null
        }

        private fun resetProtocolState() {
            sessionId = null
            initialized = false
            protocolVersion = LATEST_PROTOCOL_VERSION
            serverCapabilities = JsonObject(emptyMap())
            serverInfo = null
            instructions = null
        }

        private suspend fun serverRequest(message: JsonObject): JsonObject {
            // Reuse BaseSession's private server request logic via a synthetic message dispatch.
            val id = message["id"] ?: JsonNull
            val method = message["method"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
            return try {
                val result: JsonElement = when (method) {
                    "ping" -> JsonObject(emptyMap())
                    "roots/list" -> buildJsonObject {
                        put("roots", buildJsonArray { handlers.roots().forEach { add(it) } })
                    }
                    "sampling/createMessage" ->
                        handlers.sample(params) ?: throw McpException("Sampling is not supported")
                    "elicitation/create" -> handlers.elicit(params)
                    else -> throw McpException("Method not found: $method")
                }
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("result", result)
                }
            } catch (e: Exception) {
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("error", buildJsonObject {
                        put("code", -32603)
                        put("message", e.message ?: "Server request failed")
                    })
                }
            }
        }

        private fun serverNotification(message: JsonObject, method: String) {
            when (method) {
                "notifications/message" -> {
                    val params = message["params"] as? JsonObject
                    handlers.onLog(
                        params?.get("level")?.jsonPrimitive?.contentOrNull ?: "info",
                        params?.get("logger")?.jsonPrimitive?.contentOrNull,
                        params?.get("data")
                    )
                }
                "notifications/tools/list_changed" -> handlers.onListChanged(config.id, "tools")
                "notifications/resources/list_changed" -> handlers.onListChanged(config.id, "resources")
                "notifications/prompts/list_changed" -> handlers.onListChanged(config.id, "prompts")
                else -> Unit
            }
        }

        private inner class LegacyConnection(
            val endpointUrl: String,
            val streamResponse: Response
        ) {
            val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()

            fun register(id: Int): CompletableDeferred<JsonObject> {
                val deferred = CompletableDeferred<JsonObject>()
                pending[id] = deferred
                return deferred
            }

            fun complete(id: Int, message: JsonObject) {
                pending.remove(id)?.complete(message)
            }

            fun failAll(error: Exception) {
                pending.values.forEach { it.completeExceptionally(error) }
                pending.clear()
            }

            fun close() {
                failAll(McpException("Legacy MCP connection closed"))
                runCatching { streamResponse.close() }
            }
        }
    }
}
