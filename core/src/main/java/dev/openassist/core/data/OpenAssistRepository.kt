package dev.openassist.core.data

import android.content.Context
import dev.openassist.core.device.AlarmsTimersMcpServer
import dev.openassist.core.device.AppIntentsMcpServer
import dev.openassist.core.device.ContextMcpServer
import dev.openassist.core.device.DeviceControlsMcpServer
import dev.openassist.core.device.LocationMcpServer
import dev.openassist.core.device.WebSearchMcpServer
import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.mcp.InMemoryMcpCredentialStore
import dev.openassist.core.mcp.McpAuthorizationLaunch
import dev.openassist.core.mcp.McpClient
import dev.openassist.core.mcp.FilteredMcpInProcessServer
import dev.openassist.core.mcp.McpClientHandlers
import dev.openassist.core.mcp.McpCredentialStore
import dev.openassist.core.mcp.McpOAuth
import dev.openassist.core.mcp.McpOAuthToken
import dev.openassist.core.mcp.McpPrompt
import dev.openassist.core.mcp.McpResource
import dev.openassist.core.mcp.McpResourceTemplate
import dev.openassist.core.mcp.McpServerDetails
import dev.openassist.core.mcp.McpTool
import dev.openassist.core.math.MathMcpServer
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.provider.ProviderClient
import dev.openassist.core.provider.StreamEvent
import dev.openassist.core.shell.ShellExecutor
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class OpenAssistRepository(context: Context) {
    val appContext: Context = context.applicationContext
    val settings = SettingsRepository(appContext)
    val secrets = SecretStore(appContext)
    val conversations = ConversationRepository(appContext)
    val providers = ProviderClient()
    private val mcpCredentials: McpCredentialStore = object : McpCredentialStore {
        override fun get(key: String): String? = secrets.get(key)
        override fun put(key: String, value: String) = secrets.set(key, value)
        override fun remove(key: String) = secrets.delete(key)
    }
    private val shellExecutor = ShellExecutor(
        java.io.File(appContext.filesDir, "conversation_workspaces")
    )
    val deviceMcp = AlarmsTimersMcpServer(appContext)
    val mathMcp = MathMcpServer()
    val contextMcp = ContextMcpServer(
        userNameProvider = { settings.userName.first().takeIf { it.isNotBlank() } },
        userProfileEnabled = {
            settings.setupMode.first() != SettingsRepository.SETUP_MODE_HOME
        }
    )
    val deviceControlsMcp = DeviceControlsMcpServer(appContext)
    val locationMcp = LocationMcpServer(appContext)
    val appIntentsMcp = AppIntentsMcpServer(appContext)
    val webSearchMcp = WebSearchMcpServer()
    val mcp = McpClient(
        credentials = mcpCredentials,
        handlers = McpClientHandlers(
            roots = {
                listOf(
                    buildJsonObject {
                        put("uri", appContext.filesDir.toURI().toString())
                        put("name", "OpenAssist files")
                    }
                )
            },
            sample = { params -> sampleWithActiveProvider(params) },
            elicit = { buildJsonObject { put("action", "decline") } },
            onLog = { _, _, _ -> },
            onListChanged = { }
        )
    )
    val chatEngine = ChatEngine(
        providers = providers,
        shell = shellExecutor,
        mcp = mcp
    )

    suspend fun activeProfile(): ProviderConfig? {
        val profiles = settings.profiles.first()
        val activeId = settings.activeProfileId.first()
        return profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()
    }

    suspend fun apiKey(profileId: String): String = settings.getApiKey(profileId)

    fun streamChat(config: ProviderConfig, messages: List<ChatMessage>): Flow<String> =
        providers.streamChat(config, settings.getApiKey(config.id), messages)

    suspend fun runChat(
        config: ProviderConfig,
        messages: List<ChatMessage>,
        allowShell: Boolean,
        conversationId: String? = null,
        onText: suspend (String) -> Unit,
        onToolCall: suspend (Int) -> Unit = {},
        onChimeAcknowledgement: suspend () -> Unit = {}
    ): String {
        val disabledAlarmsTools = settings.disabledAlarmsTimersTools.first().toSet()
        val disabledMathTools = settings.disabledMathTools.first().toSet()
        val disabledContextTools = settings.disabledContextTools.first().toSet()
        val disabledDeviceControlsTools = settings.disabledDeviceControlsTools.first().toSet()
        val disabledLocationTools = settings.disabledLocationTools.first().toSet()
        val disabledAppIntentsTools = settings.disabledAppIntentsTools.first().toSet()
        val disabledWebSearchTools = settings.disabledWebSearchTools.first().toSet()
        return chatEngine.run(
            config = config,
            apiKey = settings.getApiKey(config.id),
            history = messages,
            allowShell = allowShell,
            onText = onText,
            onToolCall = onToolCall,
            mcpServers = settings.mcpServers.first(),
            skills = settings.skills.first(),
            inProcessServers = buildList {
                if (settings.alarmsTimersMcpEnabled.first()) {
                    add(FilteredMcpInProcessServer(deviceMcp, disabledAlarmsTools))
                }
                if (settings.mathMcpEnabled.first()) {
                    add(FilteredMcpInProcessServer(mathMcp, disabledMathTools))
                }
                if (settings.contextMcpEnabled.first()) {
                    add(FilteredMcpInProcessServer(contextMcp, disabledContextTools))
                }
                if (settings.deviceControlsMcpEnabled.first()) {
                    add(FilteredMcpInProcessServer(deviceControlsMcp, disabledDeviceControlsTools))
                }
                if (settings.locationMcpEnabled.first()) {
                    add(FilteredMcpInProcessServer(locationMcp, disabledLocationTools))
                }
                if (settings.appIntentsMcpEnabled.first()) {
                    add(FilteredMcpInProcessServer(appIntentsMcp, disabledAppIntentsTools))
                }
                if (settings.webSearchMcpEnabled.first()) {
                    add(FilteredMcpInProcessServer(webSearchMcp, disabledWebSearchTools))
                }
            },
            conversationWorkspaceId = conversationId,
            maxToolCalls = settings.maxToolCalls.first(),
            allowChimeAcknowledgement = settings.chimeReplies.first(),
            onChimeAcknowledgement = onChimeAcknowledgement
        )
    }

    suspend fun deleteConversation(threadId: String) {
        conversations.deleteThread(threadId)
        shellExecutor.deleteWorkspace(threadId)
    }

    suspend fun clearConversations() {
        conversations.clearAll()
        shellExecutor.deleteAllWorkspaces()
    }

    suspend fun listBuiltinMcpTools(): List<McpTool> = deviceMcp.listTools()

    suspend fun listMathMcpTools(): List<McpTool> = mathMcp.listTools()

    suspend fun listContextMcpTools(): List<McpTool> = contextMcp.listTools()

    suspend fun listDeviceControlsMcpTools(): List<McpTool> = deviceControlsMcp.listTools()

    suspend fun listLocationMcpTools(): List<McpTool> = locationMcp.listTools()

    suspend fun listAppIntentsMcpTools(): List<McpTool> = appIntentsMcp.listTools()

    suspend fun listWebSearchMcpTools(): List<McpTool> = webSearchMcp.listTools()

    suspend fun listMcpTools(config: McpServerConfig): List<McpTool> = mcp.listTools(config)

    suspend fun listMcpResources(config: McpServerConfig): List<McpResource> =
        mcp.listResources(config)

    suspend fun listMcpResourceTemplates(config: McpServerConfig): List<McpResourceTemplate> =
        mcp.listResourceTemplates(config)

    suspend fun listMcpPrompts(config: McpServerConfig): List<McpPrompt> =
        mcp.listPrompts(config)

    suspend fun describeMcpServer(config: McpServerConfig): McpServerDetails =
        mcp.describeServer(config)

    suspend fun readMcpResource(config: McpServerConfig, uri: String): String =
        mcp.readResource(config, uri)

    suspend fun getMcpPrompt(
        config: McpServerConfig,
        name: String,
        arguments: Map<String, String> = emptyMap()
    ): String = mcp.getPrompt(config, name, arguments)

    suspend fun beginMcpAuthorization(
        server: McpServerConfig,
        redirectUri: String = McpOAuth.DEFAULT_REDIRECT_URI,
        extraScope: String? = null
    ): McpAuthorizationLaunch = mcp.beginAuthorization(server, redirectUri, extraScope)

    suspend fun completeMcpAuthorization(
        server: McpServerConfig,
        redirectUri: String,
        callbackUri: String
    ): McpOAuthToken = mcp.completeAuthorization(server, redirectUri, callbackUri)

    fun signOutMcp(serverId: String) = mcp.signOut(serverId)

    fun mcpHasToken(serverId: String): Boolean = mcp.oauth.hasToken(serverId)

    fun mcpTokenScope(serverId: String): String? = mcp.oauth.tokenScope(serverId)

    fun getMcpClientSecret(serverId: String): String = mcp.oauth.getManualClientSecret(serverId)

    fun setMcpClientSecret(serverId: String, secret: String) =
        mcp.oauth.setManualClientSecret(serverId, secret)

    fun invalidateMcpSession(serverId: String) = mcp.invalidateSession(serverId)

    suspend fun listModels(config: ProviderConfig, apiKey: String): List<String> =
        providers.listModels(config, apiKey)

    suspend fun testConnection(config: ProviderConfig, apiKey: String): String {
        val models = listModels(config, apiKey)
        return if (models.isEmpty()) "Connected (no models listed)"
        else "Connected — ${models.size} model(s): ${models.take(4).joinToString(", ")}"
    }

    private suspend fun sampleWithActiveProvider(params: JsonObject): JsonObject {
        val profile = activeProfile()
            ?: throw IllegalStateException("No active provider profile configured for MCP sampling")
        val systemPrompt = params["systemPrompt"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: profile.systemPrompt
        val maxTokens = params["maxTokens"]?.jsonPrimitive?.intOrNull
            ?.coerceAtLeast(1) ?: profile.maxTokens
        val temperature = params["temperature"]?.jsonPrimitive?.contentOrNull
            ?.toDoubleOrNull()?.coerceIn(0.0, 2.0) ?: profile.temperature
        val requestConfig = profile.copy(
            systemPrompt = systemPrompt,
            maxTokens = maxTokens,
            temperature = temperature,
            stream = false
        )
        val messages = (params["messages"] as? JsonArray)?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val role = obj["role"]?.jsonPrimitive?.contentOrNull ?: "user"
            ChatMessage(role = role, content = extractMcpText(obj["content"]))
        }.orEmpty()
        val text = StringBuilder()
        providers.streamTurn(requestConfig, apiKey(profile.id), messages, emptyList()).collect { event ->
            if (event is StreamEvent.Text) text.append(event.delta)
        }
        return buildJsonObject {
            put("role", "assistant")
            put("content", buildJsonObject {
                put("type", "text")
                put("text", text.toString())
            })
            put("model", profile.model)
            put("stopReason", "endTurn")
        }
    }

    private fun extractMcpText(element: JsonElement?): String = when (element) {
        is JsonObject -> when (element["type"]?.jsonPrimitive?.contentOrNull) {
            "text" -> element["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            else -> element.toString()
        }
        is JsonArray -> element.joinToString("\n") { extractMcpText(it) }
        is JsonPrimitive -> element.contentOrNull.orEmpty()
        else -> ""
    }
}
