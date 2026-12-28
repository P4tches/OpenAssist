package dev.openassist

import android.Manifest
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.mcp.McpAuthRequiredException
import dev.openassist.core.mcp.McpOAuth
import dev.openassist.core.mcp.communityMcpTemplates
import dev.openassist.core.mcp.McpServerDetails
import dev.openassist.core.mcp.McpTool
import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.model.SkillConfig
import dev.openassist.wake.WakeWordRuntime
import dev.openassist.ui.SkillEditorDialog
import dev.openassist.ui.ToolChecklistDialog
import dev.openassist.ui.sortMcpServersAlphabetically
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_FINE_LOCATION
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_COARSE_LOCATION
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

class McpActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        WakeWordRuntime.foregroundPageBlocked = true
    }

    override fun onPause() {
        WakeWordRuntime.foregroundPageBlocked = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as OpenAssistApp
        setContent {
            val themeMode by app.repo.settings.themeMode.collectAsStateWithLifecycle(
                initialValue = SettingsRepository.THEME_MODE_AUTO
            )
            val dynamicColor by app.repo.settings.dynamicColorEnabled.collectAsStateWithLifecycle(
                initialValue = true
            )
            OpenAssistTheme(themeMode, dynamicColor) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    McpScreen()
                }
            }
        }
    }
}

@Composable
private fun McpScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as OpenAssistApp
    val repo = app.repo
    val scope = rememberCoroutineScope()
    val servers by repo.settings.mcpServers.collectAsStateWithLifecycle(initialValue = emptyList())
    val skills by repo.settings.skills.collectAsStateWithLifecycle(initialValue = emptyList())
    val orderedSkills = remember(skills) {
        skills.sortedBy { it.displayName.lowercase() }
    }
    val alarmsTimersEnabled by repo.settings.alarmsTimersMcpEnabled.collectAsStateWithLifecycle(initialValue = true)
    val appIntentsEnabled by repo.settings.appIntentsMcpEnabled.collectAsStateWithLifecycle(initialValue = true)
    val mathEnabled by repo.settings.mathMcpEnabled.collectAsStateWithLifecycle(initialValue = true)
    val contextEnabled by repo.settings.contextMcpEnabled.collectAsStateWithLifecycle(initialValue = true)
    val deviceControlsEnabled by repo.settings.deviceControlsMcpEnabled.collectAsStateWithLifecycle(initialValue = true)
    val locationEnabled by repo.settings.locationMcpEnabled.collectAsStateWithLifecycle(initialValue = false)
    val webSearchEnabled by repo.settings.webSearchMcpEnabled.collectAsStateWithLifecycle(initialValue = true)
    val disabledAlarmsTimersTools by repo.settings.disabledAlarmsTimersTools.collectAsStateWithLifecycle(initialValue = emptyList())
    val disabledAppIntentsTools by repo.settings.disabledAppIntentsTools.collectAsStateWithLifecycle(initialValue = emptyList())
    val disabledMathTools by repo.settings.disabledMathTools.collectAsStateWithLifecycle(initialValue = emptyList())
    val disabledContextTools by repo.settings.disabledContextTools.collectAsStateWithLifecycle(initialValue = emptyList())
    val disabledDeviceControlsTools by repo.settings.disabledDeviceControlsTools.collectAsStateWithLifecycle(initialValue = emptyList())
    val disabledLocationTools by repo.settings.disabledLocationTools.collectAsStateWithLifecycle(initialValue = emptyList())
    val disabledWebSearchTools by repo.settings.disabledWebSearchTools.collectAsStateWithLifecycle(initialValue = emptyList())
    val userName by repo.settings.userName.collectAsStateWithLifecycle(initialValue = "")
    val setupMode by repo.settings.setupMode.collectAsStateWithLifecycle(initialValue = null)
    val isPhoneSetup = setupMode != SettingsRepository.SETUP_MODE_HOME
    val authStates by app.mcpAuth.states.collectAsStateWithLifecycle(initialValue = emptyMap())
    var builtinTools by remember { mutableStateOf<List<McpTool>>(emptyList()) }
    var appIntentsTools by remember { mutableStateOf<List<McpTool>>(emptyList()) }
    var mathTools by remember { mutableStateOf<List<McpTool>>(emptyList()) }
    var contextTools by remember { mutableStateOf<List<McpTool>>(emptyList()) }
    var deviceControlsTools by remember { mutableStateOf<List<McpTool>>(emptyList()) }
    var locationTools by remember { mutableStateOf<List<McpTool>>(emptyList()) }
    var webSearchTools by remember { mutableStateOf<List<McpTool>>(emptyList()) }
    var locationPermissionGranted by remember { mutableStateOf(hasLocationPermission(context)) }
    var pendingEnableLocation by remember { mutableStateOf(false) }
    var userNameDraft by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<McpServerConfig?>(null) }
    var editingSkill by remember { mutableStateOf<SkillConfig?>(null) }
    var inspecting by remember { mutableStateOf<McpServerConfig?>(null) }
    var editingTools by remember { mutableStateOf<McpServerConfig?>(null) }
    var showAlarmsTools by remember { mutableStateOf(false) }
    var showAppIntentsTools by remember { mutableStateOf(false) }
    var showMathTools by remember { mutableStateOf(false) }
    var showContextTools by remember { mutableStateOf(false) }
    var showDeviceControlsTools by remember { mutableStateOf(false) }
    var showLocationTools by remember { mutableStateOf(false) }
    var showWebSearchTools by remember { mutableStateOf(false) }
    var statuses by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var testing by remember { mutableStateOf<Set<String>>(emptySet()) }
    var requiredScopes by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        locationPermissionGranted = hasLocationPermission(context)
        if (locationPermissionGranted && pendingEnableLocation) {
            scope.launch { repo.settings.setLocationMcpEnabled(true) }
        }
        pendingEnableLocation = false
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                locationPermissionGranted = hasLocationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        builtinTools = repo.listBuiltinMcpTools()
        appIntentsTools = repo.listAppIntentsMcpTools()
        mathTools = repo.listMathMcpTools()
        deviceControlsTools = repo.listDeviceControlsMcpTools()
        locationTools = repo.listLocationMcpTools()
        webSearchTools = repo.listWebSearchMcpTools()
    }
    LaunchedEffect(setupMode) {
        contextTools = repo.listContextMcpTools()
    }
    LaunchedEffect(userName) {
        if (userNameDraft.trim() != userName) userNameDraft = userName
    }
    LaunchedEffect(userNameDraft) {
        delay(500)
        if (userNameDraft.trim() != userName) {
            repo.settings.setUserName(userNameDraft)
        }
    }

    Scaffold { padding ->
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("MCP & Skills", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "MCP servers extend the assistant with tools and data. Skills are reusable instruction bundles the assistant loads on demand. Managed together here, separately from Settings.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        item {
            Text("Built-in servers", style = MaterialTheme.typography.titleMedium)
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Alarms & Timers (built-in)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Built-in in-app MCP server. Alarms and timers are scheduled by OpenAssist with AlarmManager and fire with a looping alarm sound, vibration, and full-screen alert.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                when {
                                    builtinTools.isEmpty() -> "Loading tools…"
                                    else -> {
                                        val enabled = builtinTools.filter { it.name !in disabledAlarmsTimersTools }
                                        "${enabled.size} of ${builtinTools.size} tool(s) enabled" +
                                            if (enabled.isNotEmpty()) ": " + enabled.joinToString(", ") { it.name }
                                            else ""
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = alarmsTimersEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    repo.settings.setAlarmsTimersMcpEnabled(enabled)
                                }
                            }
                        )
                    }
                    OutlinedButton(
                        enabled = builtinTools.isNotEmpty(),
                        onClick = { showAlarmsTools = true }
                    ) { Text("Choose tools") }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "App Intents (built-in)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Send generic Android intents to installed apps, search apps, or launch app-specific deep links and actions.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                when {
                                    appIntentsTools.isEmpty() -> "Loading tools…"
                                    else -> {
                                        val enabled = appIntentsTools.filter { it.name !in disabledAppIntentsTools }
                                        "${enabled.size} of ${appIntentsTools.size} tool(s) enabled" +
                                            if (enabled.isNotEmpty()) ": " + enabled.joinToString(", ") { it.name }
                                            else ""
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = appIntentsEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    repo.settings.setAppIntentsMcpEnabled(enabled)
                                }
                            }
                        )
                    }
                    OutlinedButton(
                        enabled = appIntentsTools.isNotEmpty(),
                        onClick = { showAppIntentsTools = true }
                    ) { Text("Choose tools") }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Context (built-in)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                if (isPhoneSetup) {
                                    "Built-in local context for date, time, timezone, day context, assistant mode, and user name."
                                } else {
                                    "Built-in local context for date, time, timezone, day context, and assistant mode. User profile tools are hidden in Google Home setup mode."
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                when {
                                    contextTools.isEmpty() -> "Loading tools…"
                                    else -> {
                                        val enabled = contextTools.filter { it.name !in disabledContextTools }
                                        "${enabled.size} of ${contextTools.size} tool(s) enabled" +
                                            if (enabled.isNotEmpty()) ": " + enabled.joinToString(", ") { it.name }
                                            else ""
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = contextEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    repo.settings.setContextMcpEnabled(enabled)
                                }
                            }
                        )
                    }
                    if (isPhoneSetup) {
                        OutlinedTextField(
                            value = userNameDraft,
                            onValueChange = { userNameDraft = it },
                            label = { Text("Your name") },
                            placeholder = { Text("e.g. Alex") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Text(
                            "Used by the Context user-profile tool so replies can address you by name. Stored only on this device.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Text(
                            "Shared-device mode: personal name and user-profile tools are hidden. Switch to Gemini App Replacement in onboarding to enable them.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedButton(
                        enabled = contextTools.isNotEmpty(),
                        onClick = { showContextTools = true }
                    ) { Text("Choose tools") }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Device Controls (built-in)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Built-in local device controls, starting with media volume on a 10-step scale (0 muted, 10 max). Supports commands like “volume up two” or “set volume to 5”.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                when {
                                    deviceControlsTools.isEmpty() -> "Loading tools…"
                                    else -> {
                                        val enabled = deviceControlsTools.filter { it.name !in disabledDeviceControlsTools }
                                        "${enabled.size} of ${deviceControlsTools.size} tool(s) enabled" +
                                            if (enabled.isNotEmpty()) ": " + enabled.joinToString(", ") { it.name }
                                            else ""
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = deviceControlsEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    repo.settings.setDeviceControlsMcpEnabled(enabled)
                                }
                            }
                        )
                    }
                    OutlinedButton(
                        enabled = deviceControlsTools.isNotEmpty(),
                        onClick = { showDeviceControlsTools = true }
                    ) { Text("Choose tools") }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Location (built-in)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Opt-in location access. Disabled by default until you enable it and grant location permission. Only exposes current or last-known coordinates when called.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                if (locationPermissionGranted) {
                                    "Location permission: granted"
                                } else {
                                    "Location permission: not granted"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (locationPermissionGranted) {
                                    openAssistSuccessColor()
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                            Text(
                                when {
                                    locationTools.isEmpty() -> "Loading tools…"
                                    else -> {
                                        val enabled = locationTools.filter { it.name !in disabledLocationTools }
                                        "${enabled.size} of ${locationTools.size} tool(s) enabled" +
                                            if (enabled.isNotEmpty()) ": " + enabled.joinToString(", ") { it.name }
                                            else ""
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = locationEnabled,
                            onCheckedChange = { enabled ->
                                if (!enabled) {
                                    scope.launch { repo.settings.setLocationMcpEnabled(false) }
                                } else if (locationPermissionGranted) {
                                    scope.launch { repo.settings.setLocationMcpEnabled(true) }
                                } else {
                                    pendingEnableLocation = true
                                    locationPermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION
                                        )
                                    )
                                }
                            }
                        )
                    }
                    if (!locationPermissionGranted) {
                        OutlinedButton(onClick = {
                            pendingEnableLocation = false
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }) { Text("Grant location permission") }
                    }
                    OutlinedButton(
                        enabled = locationTools.isNotEmpty(),
                        onClick = { showLocationTools = true }
                    ) { Text("Choose tools") }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Math (built-in)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Built-in math evaluator for arithmetic, functions, constants, percentages, factorials, and LaTeX-style notation (\\frac, \\sqrt, \\pi, \\cdot, powers).",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                when {
                                    mathTools.isEmpty() -> "Loading tools…"
                                    else -> {
                                        val enabled = mathTools.filter { it.name !in disabledMathTools }
                                        "${enabled.size} of ${mathTools.size} tool(s) enabled" +
                                            if (enabled.isNotEmpty()) ": " + enabled.joinToString(", ") { it.name }
                                            else ""
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = mathEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    repo.settings.setMathMcpEnabled(enabled)
                                }
                            }
                        )
                    }
                    OutlinedButton(
                        enabled = mathTools.isNotEmpty(),
                        onClick = { showMathTools = true }
                    ) { Text("Choose tools") }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Web Search (built-in)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Built-in web search using Bing RSS plus fetch_page, which grabs a page and converts its main content to Markdown. Requires internet.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                when {
                                    webSearchTools.isEmpty() -> "Loading tools…"
                                    else -> {
                                        val enabled = webSearchTools.filter { it.name !in disabledWebSearchTools }
                                        "${enabled.size} of ${webSearchTools.size} tool(s) enabled" +
                                            if (enabled.isNotEmpty()) ": " + enabled.joinToString(", ") { it.name }
                                            else ""
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = webSearchEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    repo.settings.setWebSearchMcpEnabled(enabled)
                                }
                            }
                        )
                    }
                    OutlinedButton(
                        enabled = webSearchTools.isNotEmpty(),
                        onClick = { showWebSearchTools = true }
                    ) { Text("Choose tools") }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Your servers", style = MaterialTheme.typography.titleMedium)
                Button(onClick = {
                    editing = repo.settings.newMcpServer()
                }) { Text("Add") }
            }
        }

        if (servers.isEmpty()) {
            item {
                Text(
                    "No custom MCP servers yet. Add an HTTP MCP endpoint to expose its tools to the assistant.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        items(sortMcpServersAlphabetically(servers), key = { it.id }) { server ->
            val status = statuses[server.id]
            val authStatus = authStates[server.id]
            val isTesting = server.id in testing
            val hasToken = repo.mcpHasToken(server.id)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                server.displayName + if (server.enabled) "" else "  (disabled)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                server.url.ifBlank { "No URL" } +
                                    if (server.allowInsecureTls) "  (insecure allowed)" else "",
                                style = MaterialTheme.typography.bodySmall
                            )
                            val authLine = if (hasToken) {
                                "OAuth: authorized" +
                                    repo.mcpTokenScope(server.id)?.let { " ($it)" }.orEmpty()
                            } else {
                                "OAuth: not authorized (headers may still provide credentials)"
                            }
                            Text(authLine, style = MaterialTheme.typography.bodySmall)
                            if (server.headers.isNotEmpty()) {
                                Text(
                                    "${server.headers.size} custom header(s)",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (server.disabledTools.isNotEmpty()) {
                                Text(
                                    "${server.disabledTools.size} tool(s) disabled",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        IconButton(onClick = { editing = server }) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit MCP server")
                        }
                        IconButton(onClick = {
                            scope.launch {
                                repo.settings.deleteMcpServer(server.id)
                                app.mcpAuth.signOut(server.id)
                                repo.setMcpClientSecret(server.id, "")
                                statuses = statuses - server.id
                                requiredScopes = requiredScopes - server.id
                            }
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete MCP server")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            enabled = !(authStatus?.running == true),
                            onClick = {
                                app.mcpAuth.start(server, requiredScopes[server.id])
                            }
                        ) {
                            Text(
                                when {
                                    authStatus?.running == true -> "Authorizing…"
                                    hasToken -> "Re-authorize"
                                    else -> "Authorize"
                                }
                            )
                        }
                        if (hasToken) {
                            OutlinedButton(onClick = {
                                app.mcpAuth.signOut(server.id)
                                statuses = statuses - server.id
                                requiredScopes = requiredScopes - server.id
                            }) { Text("Sign out") }
                        }
                        Spacer(Modifier.weight(1f))
                        Text("Enabled", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = server.enabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    repo.settings.setMcpServerEnabled(server.id, enabled)
                                    repo.invalidateMcpSession(server.id)
                                }
                            }
                        )
                    }
                    authStatus?.let { flow ->
                        if (flow.error != null) {
                            Text(
                                flow.error,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else if (flow.message != null) {
                            Text(flow.message, style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            enabled = !isTesting,
                            onClick = {
                                testing = testing + server.id
                                statuses = statuses + (server.id to "Connecting…")
                                scope.launch {
                                    val message = try {
                                        val details = repo.describeMcpServer(server)
                                        "Connected — ${details.tools.size} tool(s), " +
                                            "${details.resources.size} resource(s), " +
                                            "${details.prompts.size} prompt(s) " +
                                            "(MCP ${details.protocolVersion})"
                                    } catch (e: McpAuthRequiredException) {
                                        requiredScopes = requiredScopes + (server.id to e.requiredScope)
                                        "Authorization required" +
                                            if (!e.requiredScope.isNullOrBlank()) ": ${e.requiredScope}" else " — tap Authorize"
                                    } catch (e: Exception) {
                                        e.message ?: "Connection failed"
                                    }
                                    statuses = statuses + (server.id to message)
                                    testing = testing - server.id
                                }
                            }
                        ) { Text(if (isTesting) "Testing…" else "Test") }
                        OutlinedButton(onClick = { inspecting = server }) { Text("Inspect") }
                        OutlinedButton(onClick = { editingTools = server }) { Text("Choose tools") }
                    }
                    status?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        "OAuth redirect URI: ${McpOAuth.DEFAULT_REDIRECT_URI}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Community templates", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Starting points for popular MCP servers. Add one to Your servers, then adjust the endpoint and authorize it like any other server.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        items(communityMcpTemplates, key = { "template-${it.id}" }) { template ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(template.name, style = MaterialTheme.typography.titleSmall)
                    Text(template.description, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Endpoint: ${template.url}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        template.setupInstructions,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(
                        onClick = { editing = template.newServer() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Add to Your servers") }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Skills", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { editingSkill = repo.settings.newSkill() }) { Text("Add") }
            }
        }
        if (orderedSkills.isEmpty()) {
            item {
                Text(
                    "No skills yet. Add reusable instructions with a name, when-to-use description, and full instructions.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        items(orderedSkills, key = { "skill-${it.id}" }) { skill ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                skill.displayName + if (skill.enabled) "" else "  (disabled)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            if (skill.description.isNotBlank()) {
                                Text(skill.description, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                skill.instructions.lines().firstOrNull().orEmpty().take(120) +
                                    if (skill.instructions.length > 120) "…" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { editingSkill = skill }) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit skill")
                        }
                        IconButton(onClick = {
                            scope.launch { repo.settings.deleteSkill(skill.id) }
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete skill")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        Text(
                            if (skill.enabled) "Enabled" else "Disabled",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Switch(
                            checked = skill.enabled,
                            onCheckedChange = { enabled ->
                                scope.launch { repo.settings.setSkillEnabled(skill.id, enabled) }
                            }
                        )
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(24.dp))
        }
    }
    }

    editing?.let { server ->
        McpServerEditorDialog(
            server = server,
            isNew = servers.none { it.id == server.id },
            existingClientSecret = repo.getMcpClientSecret(server.id),
            onDismiss = { editing = null },
            onSave = { saved, clientSecret ->
                scope.launch {
                    repo.settings.saveMcpServer(saved)
                    repo.setMcpClientSecret(saved.id, clientSecret)
                    repo.invalidateMcpSession(saved.id)
                    statuses = statuses - saved.id
                    editing = null
                }
            }
        )
    }

    inspecting?.let { server ->
        McpInspectorDialog(
            server = server,
            repo = repo,
            onDismiss = { inspecting = null }
        )
    }

    if (showAlarmsTools) {
        ToolChecklistDialog(
            title = "Alarms & Timers tools",
            tools = builtinTools,
            existingDisabled = disabledAlarmsTimersTools.toSet(),
            onDismiss = { showAlarmsTools = false },
            onSave = { disabled ->
                scope.launch {
                    repo.settings.setAlarmsTimersMcpDisabledTools(disabled)
                    showAlarmsTools = false
                }
            }
        )
    }

    if (showAppIntentsTools) {
        ToolChecklistDialog(
            title = "App Intents tools",
            tools = appIntentsTools,
            existingDisabled = disabledAppIntentsTools.toSet(),
            onDismiss = { showAppIntentsTools = false },
            onSave = { disabled ->
                scope.launch {
                    repo.settings.setAppIntentsMcpDisabledTools(disabled)
                    showAppIntentsTools = false
                }
            }
        )
    }

    if (showMathTools) {
        ToolChecklistDialog(
            title = "Math tools",
            tools = mathTools,
            existingDisabled = disabledMathTools.toSet(),
            onDismiss = { showMathTools = false },
            onSave = { disabled ->
                scope.launch {
                    repo.settings.setMathMcpDisabledTools(disabled)
                    showMathTools = false
                }
            }
        )
    }

    if (showContextTools) {
        ToolChecklistDialog(
            title = "Context tools",
            tools = contextTools,
            existingDisabled = disabledContextTools.toSet(),
            onDismiss = { showContextTools = false },
            onSave = { disabled ->
                scope.launch {
                    repo.settings.setContextMcpDisabledTools(disabled)
                    showContextTools = false
                }
            }
        )
    }

    if (showDeviceControlsTools) {
        ToolChecklistDialog(
            title = "Device Controls tools",
            tools = deviceControlsTools,
            existingDisabled = disabledDeviceControlsTools.toSet(),
            onDismiss = { showDeviceControlsTools = false },
            onSave = { disabled ->
                scope.launch {
                    repo.settings.setDeviceControlsMcpDisabledTools(disabled)
                    showDeviceControlsTools = false
                }
            }
        )
    }

    if (showLocationTools) {
        ToolChecklistDialog(
            title = "Location tools",
            tools = locationTools,
            existingDisabled = disabledLocationTools.toSet(),
            onDismiss = { showLocationTools = false },
            onSave = { disabled ->
                scope.launch {
                    repo.settings.setLocationMcpDisabledTools(disabled)
                    showLocationTools = false
                }
            }
        )
    }

    if (showWebSearchTools) {
        ToolChecklistDialog(
            title = "Web Search tools",
            tools = webSearchTools,
            existingDisabled = disabledWebSearchTools.toSet(),
            onDismiss = { showWebSearchTools = false },
            onSave = { disabled ->
                scope.launch {
                    repo.settings.setWebSearchMcpDisabledTools(disabled)
                    showWebSearchTools = false
                }
            }
        )
    }

    editingTools?.let { server ->
        McpServerToolsDialog(
            server = server,
            repo = repo,
            onDismiss = { editingTools = null },
            onSave = { disabled ->
                scope.launch {
                    repo.settings.setMcpServerDisabledTools(server.id, disabled)
                    editingTools = null
                }
            }
        )
    }
    editingSkill?.let { skill ->
        SkillEditorDialog(
            skill = skill,
            onDismiss = { editingSkill = null },
            onSave = { saved ->
                scope.launch {
                    repo.settings.saveSkill(saved)
                    editingSkill = null
                }
            }
        )
    }
}

@Composable
private fun McpServerToolsDialog(
    server: McpServerConfig,
    repo: dev.openassist.core.data.OpenAssistRepository,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit
) {
    var loading by remember(server.id) { mutableStateOf(true) }
    var error by remember(server.id) { mutableStateOf<String?>(null) }
    var tools by remember(server.id) { mutableStateOf<List<McpTool>>(emptyList()) }
    var reloadKey by remember(server.id) { mutableStateOf(0) }

    LaunchedEffect(server.id, reloadKey) {
        loading = true
        error = null
        try {
            tools = repo.listMcpTools(server, forceRefresh = reloadKey > 0)
        } catch (e: Exception) {
            error = e.message ?: "Could not fetch tools"
            tools = emptyList()
        }
        loading = false
    }

    ToolChecklistDialog(
        title = "Tools for ${server.displayName}",
        tools = tools,
        existingDisabled = server.disabledTools.toSet(),
        loading = loading,
        error = error,
        onRetry = { reloadKey++ },
        onDismiss = onDismiss,
        onSave = onSave
    )
}

@Composable
internal fun McpServerEditorDialog(
    server: McpServerConfig,
    isNew: Boolean,
    existingClientSecret: String,
    onDismiss: () -> Unit,
    onSave: (McpServerConfig, String) -> Unit
) {
    var name by remember(server.id) { mutableStateOf(server.name) }
    var url by remember(server.id) { mutableStateOf(server.url) }
    var headersText by remember(server.id) {
        mutableStateOf(server.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" })
    }
    var clientId by remember(server.id) { mutableStateOf(server.clientId) }
    var clientSecret by remember(server.id) { mutableStateOf(existingClientSecret) }
    var oauthScopes by remember(server.id) { mutableStateOf(server.oauthScopes) }
    var authorizationServer by remember(server.id) { mutableStateOf(server.authorizationServer) }
    var enabled by remember(server.id) { mutableStateOf(server.enabled) }
    var allowInsecure by remember(server.id) { mutableStateOf(server.allowInsecureTls) }
    var validationError by remember { mutableStateOf<String?>(null) }

    fun parseHeaders(): Map<String, String> = headersText.lines().mapNotNull { line ->
        val index = line.indexOf(':')
        if (index <= 0) return@mapNotNull null
        val key = line.substring(0, index).trim()
        val value = line.substring(index + 1).trim()
        if (key.isEmpty()) null else key to value
    }.toMap()

    fun build(): McpServerConfig = server.copy(
        name = name.trim(),
        url = url.trim(),
        headers = parseHeaders(),
        clientId = clientId.trim(),
        oauthScopes = oauthScopes.trim(),
        authorizationServer = authorizationServer.trim(),
        enabled = enabled,
        allowInsecureTls = allowInsecure
    )

    fun validate(built: McpServerConfig): String? {
        if (!built.url.startsWith("https://") && !built.url.startsWith("http://")) {
            return "Server URL must start with http:// or https://"
        }
        if (!built.url.startsWith("https://") && !built.allowInsecureTls) {
            return "Plain HTTP requires \"Allow insecure connections\" to be enabled"
        }
        return null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 780.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    if (isNew) "Add MCP server" else "Edit MCP server",
                    style = MaterialTheme.typography.headlineSmall
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Server name") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("MCP endpoint URL (Streamable HTTP)") },
                    placeholder = { Text("https://host/mcp") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = headersText,
                    onValueChange = { headersText = it },
                    label = { Text("Custom headers (Key: Value, one per line)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                Text("OAuth 2.1", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Leave client ID empty to use dynamic client registration. " +
                        "If the server supports Client ID Metadata Documents, enter your HTTPS metadata URL as the client ID. " +
                        "Redirect URI: ${McpOAuth.DEFAULT_REDIRECT_URI}",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = clientId,
                    onValueChange = { clientId = it },
                    label = { Text("OAuth client ID (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = clientSecret,
                    onValueChange = { clientSecret = it },
                    label = { Text("OAuth client secret (optional, stored encrypted)") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = oauthScopes,
                    onValueChange = { oauthScopes = it },
                    label = { Text("OAuth scopes override (optional, space separated)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = authorizationServer,
                    onValueChange = { authorizationServer = it },
                    label = { Text("Authorization server URL override (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Allow insecure connections (HTTP / self-signed TLS)",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Switch(checked = allowInsecure, onCheckedChange = { allowInsecure = it })
                }
                if (allowInsecure) {
                    Text(
                        "Warning: traffic and certificates will not be verified. Only use on trusted networks.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Enabled (offer this server's tools in chat)",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }

                validationError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = {
                        val built = build()
                        val problem = validate(built)
                        if (problem != null) {
                            validationError = problem
                        } else {
                            onSave(built, clientSecret)
                        }
                    }) { Text("Save") }
                }
            }
        }
    }
}

@Composable
private fun McpInspectorDialog(
    server: McpServerConfig,
    repo: dev.openassist.core.data.OpenAssistRepository,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf<McpServerDetails?>(null) }
    var output by remember { mutableStateOf<String?>(null) }
    var outputLabel by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }

    LaunchedEffect(server.id) {
        loading = true
        error = null
        try {
            details = repo.describeMcpServer(server)
        } catch (e: Exception) {
            error = e.message ?: "Could not inspect server"
        }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 760.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Inspect ${server.displayName}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                if (loading) {
                    Text("Connecting and fetching capabilities…", style = MaterialTheme.typography.bodySmall)
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                details?.let { info ->
                    Text(
                        buildString {
                            append("Server: ").append(info.serverName.ifBlank { "unknown" })
                            if (!info.serverTitle.isNullOrBlank()) append(" (").append(info.serverTitle).append(")")
                            if (!info.serverVersion.isNullOrBlank()) append(" v").append(info.serverVersion)
                            append(" • MCP ").append(info.protocolVersion)
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Capabilities: ${info.capabilities}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!info.instructions.isNullOrBlank()) {
                        Text("Instructions: ${info.instructions}", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Tools (${info.tools.size})", style = MaterialTheme.typography.titleSmall)
                    info.tools.forEach { tool ->
                        Text(
                            "• ${tool.name}" +
                                (tool.title?.let { " — $it" } ?: "") +
                                (if (tool.description.isNotBlank()) "\n  ${tool.description}" else ""),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text("Resources (${info.resources.size})", style = MaterialTheme.typography.titleSmall)
                    info.resources.forEach { resource ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "• ${resource.name} <${resource.uri}>" +
                                    (resource.mimeType?.let { " [$it]" } ?: ""),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            TextButton(
                                enabled = !reading,
                                onClick = {
                                    reading = true
                                    outputLabel = resource.uri
                                    output = null
                                    scope.launch {
                                        output = try {
                                            repo.readMcpResource(server, resource.uri)
                                        } catch (e: Exception) {
                                            e.message ?: "Read failed"
                                        }
                                        reading = false
                                    }
                                }
                            ) { Text("Read") }
                        }
                    }
                    if (info.resourceTemplates.isNotEmpty()) {
                        Text(
                            "Resource templates (${info.resourceTemplates.size})",
                            style = MaterialTheme.typography.titleSmall
                        )
                        info.resourceTemplates.forEach { template ->
                            Text(
                                "• ${template.name} ${template.uriTemplate}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Text("Prompts (${info.prompts.size})", style = MaterialTheme.typography.titleSmall)
                    info.prompts.forEach { prompt ->
                        Text(
                            "• ${prompt.name}" +
                                (if (!prompt.description.isNullOrBlank()) " — ${prompt.description}" else "") +
                                if (prompt.arguments.isNotEmpty()) {
                                    "\n  args: " + prompt.arguments.joinToString(", ") {
                                        it.name + if (it.required) "*" else ""
                                    }
                                } else "",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                outputLabel?.let { label ->
                    Text("Resource output: $label", style = MaterialTheme.typography.titleSmall)
                    Text(
                        output ?: if (reading) "Reading…" else "",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
