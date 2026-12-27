package dev.openassist.core.device

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.media.MediaBrowserService
import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Built-in MCP server for generic app intents: search installed apps and launch
 * intents with actions, data URIs, MIME types, and extras.
 */
class AppIntentsMcpServer(context: Context) : McpInProcessServer {
    private val appContext = context.applicationContext
    @Volatile private var cachedApps: List<Pair<String, String>>? = null
    @Volatile private var cachedAppsAtMs = 0L

    override val id: String = "app_intents"
    override val name: String = "App Intents"
    override val description: String =
        "Send generic Android intents to installed apps and search installed apps."

    override suspend fun listTools(): List<McpTool> = listOf(
        McpTool(
            name = "search_apps",
            title = "Search apps",
            description = "Find installed apps by name or package. Returns matching app labels and package names.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "query": {"type": "string", "description": "App name or package fragment"}
                  },
                  "required": ["query"]
                }
            """.trimIndent()
        ),
        McpTool(
            name = "send_app_intent",
            title = "Send app intent",
            description = "Send a generic Android intent to an installed app. Supports action, data URI, MIME type, and flat extras. " +
                "You can target app-specific deep links/search URIs and pass them through uri. " +
                "For actual music/media playback by search query, prefer play_media.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "app": {"type": "string", "description": "Installed app label or package name"},
                    "action": {"type": "string", "description": "Android intent action (default android.intent.action.VIEW)"},
                    "uri": {"type": "string", "description": "Optional data URI, e.g. geo:0,0?q=coffee or an app-specific deep link"},
                    "type": {"type": "string", "description": "Optional MIME type"},
                    "extras": {
                      "type": "object",
                      "description": "Optional flat extras object with string, number, or boolean values"
                    }
                  },
                  "required": ["app"]
                }
            """.trimIndent()
        ),
        McpTool(
            name = "play_media",
            title = "Play media",
            description = "Ask a music/media app to actually play from a search query using its MediaBrowserService/MediaSession. " +
                "Use this for commands like 'play Christmas music in YouTube Music' instead of just opening a search screen.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "app": {"type": "string", "description": "Installed media app label or package name"},
                    "query": {"type": "string", "description": "What to play, e.g. 'Christmas music' or 'Bohemian Rhapsody'"}
                  },
                  "required": ["app", "query"]
                }
            """.trimIndent()
        )
    )

    override suspend fun callTool(toolName: String, arguments: JsonObject): String =
        when (toolName) {
            "search_apps" -> searchApps(arguments)
            "send_app_intent" -> sendAppIntent(arguments)
            "play_media" -> playMedia(arguments)
            else -> errorJson("Unknown app intents tool: $toolName")
        }

    private fun searchApps(arguments: JsonObject): String {
        val query = arguments["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (query.isBlank()) return errorJson("query is required")
        val matches = launchableApps()
            .filter {
                it.first.contains(query, ignoreCase = true) ||
                    it.second.contains(query, ignoreCase = true)
            }
            .take(20)
        return buildJsonObject {
            put("ok", true)
            put("query", query)
            put("apps", buildJsonArray {
                matches.forEach { (label, packageName) ->
                    add(buildJsonObject {
                        put("name", label)
                        put("package", packageName)
                    })
                }
            })
            put("message", if (matches.isEmpty()) "No matching apps" else "${matches.size} matching app(s)")
        }.toString()
    }

    private fun sendAppIntent(arguments: JsonObject): String {
        val appQuery = arguments["app"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (appQuery.isBlank()) return errorJson("app is required")
        val packageName = resolveApp(appQuery)
            ?: return errorJson("App not found: $appQuery")
        val action = arguments["action"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: Intent.ACTION_VIEW
        val uri = arguments["uri"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val mimeType = arguments["type"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        val intent = Intent(action).setPackage(packageName)
        if (uri != null && mimeType != null) {
            intent.setDataAndType(Uri.parse(uri), mimeType)
        } else if (uri != null) {
            intent.data = Uri.parse(uri)
        } else if (mimeType != null) {
            intent.type = mimeType
        }
        (arguments["extras"] as? JsonObject)?.forEach { (key, value) ->
            val primitive = value as? JsonPrimitive ?: return@forEach
            when {
                primitive.isString -> intent.putExtra(key, primitive.content)
                primitive.booleanOrNull != null -> intent.putExtra(key, primitive.booleanOrNull)
                primitive.intOrNull != null -> intent.putExtra(key, primitive.intOrNull)
                primitive.longOrNull != null -> intent.putExtra(key, primitive.longOrNull)
                primitive.doubleOrNull != null -> intent.putExtra(key, primitive.doubleOrNull)
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val error = runCatching { appContext.startActivity(intent) }.exceptionOrNull()
        if (error != null) {
            return errorJson("Could not send intent: ${error.message ?: "no activity found"}")
        }
        return buildJsonObject {
            put("ok", true)
            put("package", packageName)
            put("action", action)
            if (uri != null) put("uri", uri)
            put("message", "Intent sent to $packageName")
        }.toString()
    }

    private suspend fun playMedia(arguments: JsonObject): String {
        val appQuery = arguments["app"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val query = arguments["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (appQuery.isBlank()) return errorJson("app is required")
        if (query.isBlank()) return errorJson("query is required")
        val packageName = resolveApp(appQuery)
            ?: return errorJson("App not found: $appQuery")
        val service = mediaBrowserService(packageName)
            ?: return errorJson("No media browser service found for $appQuery")
        val started = requestPlayFromSearch(packageName, service.className, query)
        if (!started) {
            return errorJson("Could not start playback in $appQuery")
        }
        return buildJsonObject {
            put("ok", true)
            put("app", appQuery)
            put("package", packageName)
            put("query", query)
            put("message", "Asked $appQuery to play: $query")
        }.toString()
    }

    @Suppress("DEPRECATION")
    private fun mediaBrowserService(packageName: String): ComponentName? {
        val intent = Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(packageName)
        val services = runCatching {
            appContext.packageManager.queryIntentServices(intent, 0)
        }.getOrDefault(emptyList())
        val info = services.firstOrNull()?.serviceInfo ?: return null
        return ComponentName(packageName, info.name)
    }

    @Suppress("DEPRECATION")
    private suspend fun requestPlayFromSearch(
        packageName: String,
        serviceName: String,
        query: String
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        withTimeoutOrNull(3500L) {
            suspendCancellableCoroutine<Boolean> { continuation ->
                val handler = Handler(Looper.getMainLooper())
                var browser: MediaBrowser? = null
                val callback = object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() {
                        val connected = browser ?: return finish(false)
                        val token = connected.sessionToken
                        if (token == null) return finish(false)
                        val controller = MediaController(appContext, token)
                        val extras = Bundle().apply {
                            putString(android.app.SearchManager.QUERY, query)
                        }
                        val ok = runCatching {
                            controller.transportControls.playFromSearch(query, extras)
                        }.isSuccess
                        handler.postDelayed(
                            { runCatching { connected.disconnect() } },
                            600L
                        )
                        finish(ok)
                    }

                    override fun onConnectionFailed() = finish(false)
                    override fun onConnectionSuspended() = finish(false)

                    private fun finish(result: Boolean) {
                        if (continuation.isActive) continuation.resume(result)
                    }
                }
                browser = MediaBrowser(
                    appContext,
                    ComponentName(packageName, serviceName),
                    callback,
                    null
                )
                runCatching { browser?.connect() }.onFailure {
                    if (continuation.isActive) continuation.resume(false)
                }
                continuation.invokeOnCancellation {
                    runCatching { browser?.disconnect() }
                }
            }
        } ?: false
    }

    private fun resolveApp(query: String): String? {
        val trimmed = query.trim()
        if (trimmed.contains('.')) {
            val installed = runCatching {
                appContext.packageManager.getPackageInfo(trimmed, 0)
            }.getOrNull()
            if (installed != null) return trimmed
        }
        val apps = launchableApps()
        apps.firstOrNull { it.second.equals(trimmed, ignoreCase = true) }?.let { return it.second }
        apps.firstOrNull { it.first.equals(trimmed, ignoreCase = true) }?.let { return it.second }
        apps.firstOrNull { it.first.contains(trimmed, ignoreCase = true) }?.let { return it.second }
        return null
    }

    @Suppress("DEPRECATION")
    private fun launchableApps(): List<Pair<String, String>> {
        val now = System.currentTimeMillis()
        val cached = cachedApps
        if (cached != null && now - cachedAppsAtMs in 0 until APP_CACHE_TTL_MS) return cached
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = runCatching {
            appContext.packageManager.queryIntentActivities(intent, 0)
                .map { info ->
                    val label = info.loadLabel(appContext.packageManager)?.toString()
                        ?.takeIf { it.isNotBlank() }
                        ?: info.activityInfo.packageName
                    label to info.activityInfo.packageName
                }
                .distinctBy { it.second }
                .sortedBy { it.first.lowercase() }
        }.getOrDefault(emptyList())
        if (apps.isNotEmpty()) {
            cachedApps = apps
            cachedAppsAtMs = now
        }
        return apps
    }

    private fun errorJson(message: String): String =
        buildJsonObject { put("error", message) }.toString()

    companion object {
        private const val APP_CACHE_TTL_MS = 30_000L
    }
}
