package dev.openassist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.openassist.core.data.OpenAssistRepository
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.ProviderType
import dev.openassist.core.model.ThinkingLevel
import dev.openassist.core.provider.ProviderException
import dev.openassist.core.provider.ProviderPresets
import kotlinx.coroutines.launch

@Composable
fun ProfileEditorDialog(
    profile: ProviderConfig,
    existingKey: String,
    existingProfileNames: List<String>,
    repo: OpenAssistRepository,
    onDismiss: () -> Unit,
    onSave: (ProviderConfig, String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val initialPresetId = remember(profile.id) {
        ProviderPresets.infer(profile)?.id ?: profile.presetId
    }
    var presetId by remember(profile.id) { mutableStateOf(initialPresetId) }
    var name by remember(profile.id) {
        mutableStateOf(
            if (profile.name.isBlank()) {
                autoProfileNameForPreset(initialPresetId, existingProfileNames)
            } else {
                profile.name
            }
        )
    }
    var type by remember(profile.id) { mutableStateOf(profile.type) }
    var baseUrl by remember(profile.id) { mutableStateOf(profile.baseUrl) }
    var model by remember(profile.id) { mutableStateOf(profile.model) }
    var apiKey by remember(profile.id) { mutableStateOf(existingKey) }
    var systemPrompt by remember(profile.id) { mutableStateOf(profile.systemPrompt) }
    var temperature by remember(profile.id) { mutableStateOf(profile.temperature.toString()) }
    var maxTokens by remember(profile.id) { mutableStateOf(profile.maxTokens.toString()) }
    var thinkingLevel by remember(profile.id) { mutableStateOf(profile.thinkingLevel) }
    var headersText by remember(profile.id) {
        mutableStateOf(profile.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" })
    }
    var extraBody by remember(profile.id) { mutableStateOf(profile.extraBody.ifBlank { "{}" }) }
    var stream by remember(profile.id) { mutableStateOf(profile.stream) }
    var allowInsecure by remember(profile.id) { mutableStateOf(profile.allowInsecureTls) }
    var presetMenuOpen by remember { mutableStateOf(false) }
    var typeMenuOpen by remember { mutableStateOf(false) }
    var thinkingMenuOpen by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var fetchStatus by remember { mutableStateOf<String?>(null) }
    var fetching by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelPickerOpen by remember { mutableStateOf(false) }
    var modelQuery by remember { mutableStateOf("") }

    fun buildProfile(): ProviderConfig {
        val headers = headersText.lines().mapNotNull { line ->
            val index = line.indexOf(':')
            if (index <= 0) return@mapNotNull null
            val key = line.substring(0, index).trim()
            val value = line.substring(index + 1).trim()
            if (key.isEmpty()) null else key to value
        }.toMap()
        val presetLabel = ProviderPresets.find(presetId)?.label ?: "Provider"
        return profile.copy(
            name = uniqueProfileName(
                name.trim().ifBlank { presetLabel },
                existingProfileNames
            ),
            type = type,
            baseUrl = baseUrl.trim(),
            model = model.trim(),
            systemPrompt = systemPrompt,
            systemPromptCustom = systemPrompt != ProviderConfig.DEFAULT_SYSTEM_PROMPT,
            temperature = temperature.toDoubleOrNull()?.coerceIn(0.0, 2.0) ?: 0.7,
            maxTokens = maxTokens.toIntOrNull()?.coerceAtLeast(1) ?: 4096,
            thinkingLevel = thinkingLevel,
            headers = headers,
            extraBody = extraBody.ifBlank { "{}" },
            stream = stream,
            allowInsecureTls = allowInsecure,
            presetId = presetId
        )
    }

    fun baseUrlProblem(url: String, allowInsecureConnections: Boolean): String? {
        if (url.isBlank() ||
            !(url.startsWith("http://") || url.startsWith("https://"))
        ) return "Base URL must start with http:// or https://"
        val host = url.substringAfter("://")
            .substringBefore("/")
            .substringBefore("?")
            .substringBefore("#")
        if (host.isBlank()) return "Base URL must include a host"
        if (!url.startsWith("https://") && !allowInsecureConnections) {
            return "Plain HTTP requires \"Allow insecure connections\" to be enabled"
        }
        return null
    }

    fun validate(profile: ProviderConfig): String? {
        baseUrlProblem(profile.baseUrl, profile.allowInsecureTls)?.let { return it }
        if (profile.model.isBlank()) return "Model is required"
        return null
    }

    fun fetchModels() {
        val built = buildProfile()
        val problem = baseUrlProblem(built.baseUrl, built.allowInsecureTls)
        if (problem != null) {
            validationError = problem
            return
        }
        validationError = null
        fetching = true
        fetchStatus = "Connecting and fetching models…"
        scope.launch {
            fetchStatus = try {
                val found = repo.listModels(built, apiKey)
                models = found
                if (found.isEmpty()) {
                    "Endpoint advertised no models; you can still enter a model manually."
                } else {
                    if (model.isBlank() || model !in found) model = found.first()
                    "Found ${found.size} model(s). Tap the model field to search or choose."
                }
            } catch (e: ProviderException) {
                e.userMessage()
            } catch (e: Exception) {
                e.message ?: "Could not fetch models"
            }
            fetching = false
        }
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    if (profile.name.isBlank() && profile.baseUrl == "https://") "Add provider profile"
                    else "Edit provider profile",
                    style = MaterialTheme.typography.headlineSmall
                )
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { presetMenuOpen = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Preset: ${ProviderPresets.find(presetId)?.label ?: "Custom"}")
                    }
                    DropdownMenu(
                        expanded = presetMenuOpen,
                        onDismissRequest = { presetMenuOpen = false }
                    ) {
                        ProviderPresets.all.forEach { preset ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(preset.label)
                                        Text(
                                            preset.description,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                },
                                onClick = {
                                    val shouldRename = shouldAutoFillProfileName(
                                        name,
                                        ProviderPresets.find(presetId)?.label
                                    )
                                    presetId = preset.id
                                    if (shouldRename) {
                                        name = autoProfileNameForPreset(preset.id, existingProfileNames)
                                    }
                                    type = preset.providerType
                                    baseUrl = preset.baseUrl
                                    model = preset.defaultModel
                                    headersText = preset.defaultHeaders.entries.joinToString("\n") {
                                        "${it.key}: ${it.value}"
                                    }
                                    extraBody = preset.defaultExtraBody
                                    stream = preset.defaultStream
                                    allowInsecure = preset.defaultAllowInsecureTls
                                    models = emptyList()
                                    modelPickerOpen = false
                                    modelQuery = ""
                                    fetchStatus = null
                                    validationError = null
                                    presetMenuOpen = false
                                }
                            )
                        }
                    }
                }
                ProviderPresets.find(presetId)?.let { preset ->
                    Text(
                        preset.notes.ifBlank { preset.description },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Profile name") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    ResetSettingButton("Profile name", "empty") { name = "" }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedButton(onClick = { typeMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("API: ${type.label}")
                        }
                        DropdownMenu(expanded = typeMenuOpen, onDismissRequest = { typeMenuOpen = false }) {
                            ProviderType.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        type = option
                                        if (ProviderPresets.find(presetId)?.providerType != option) {
                                            presetId = ""
                                        }
                                        typeMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                    ResetSettingButton("API type", ProviderType.OPENAI.label) {
                        type = ProviderType.OPENAI
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Base URL (with or without /v1)") },
                        placeholder = { Text("https://host/v1") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    ResetSettingButton("Base URL", "http://localhost:8080/v1") {
                        baseUrl = "http://localhost:8080/v1"
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API key (stored encrypted)") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    ResetSettingButton("API key", "empty") { apiKey = "" }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        enabled = !fetching,
                        onClick = { fetchModels() }
                    ) { Text(if (fetching) "Fetching…" else "Fetch models") }
                    fetchStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedTextField(
                            value = model,
                            onValueChange = { if (models.isEmpty()) model = it },
                            label = { Text(if (models.isNotEmpty()) "Model (select advertised)" else "Model") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            readOnly = models.isNotEmpty(),
                            trailingIcon = {
                                if (models.isNotEmpty()) {
                                    IconButton(onClick = {
                                        modelQuery = ""
                                        modelPickerOpen = true
                                    }) {
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = "Choose model")
                                    }
                                }
                            }
                        )
                    }
                    ResetSettingButton("Model", "empty") {
                        model = ""
                        models = emptyList()
                        modelPickerOpen = false
                        modelQuery = ""
                        fetchStatus = null
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = systemPrompt,
                        onValueChange = { systemPrompt = it },
                        label = { Text("System prompt") },
                        modifier = Modifier.weight(1f),
                        minLines = 2
                    )
                    ResetSettingButton(
                        "System prompt",
                        "the default quick-assistant voice prompt"
                    ) { systemPrompt = ProviderConfig.DEFAULT_SYSTEM_PROMPT }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = temperature,
                        onValueChange = { temperature = it },
                        label = { Text("Temperature") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    ResetSettingButton("Temperature", "0.7") { temperature = "0.7" }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = maxTokens,
                        onValueChange = { maxTokens = it },
                        label = { Text("Max tokens") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    ResetSettingButton("Max tokens", "4096") { maxTokens = "4096" }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = { thinkingMenuOpen = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Thinking: ${thinkingLevel.label}")
                        }
                        DropdownMenu(
                            expanded = thinkingMenuOpen,
                            onDismissRequest = { thinkingMenuOpen = false }
                        ) {
                            ThinkingLevel.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        thinkingLevel = option
                                        thinkingMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                    ResetSettingButton("Thinking", ThinkingLevel.OFF.label) {
                        thinkingLevel = ThinkingLevel.OFF
                    }
                }
                Text(
                    if (thinkingLevel.enabled) {
                        "Thinking sends reasoning_effort on OpenAI-compatible profiles or an Anthropic thinking budget; temperature is fixed at 1."
                    } else {
                        "Thinking is off by default. Extra body JSON fields still override these settings."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = extraBody,
                        onValueChange = { extraBody = it },
                        label = { Text("Advanced extraBody JSON") },
                        modifier = Modifier.weight(1f),
                        minLines = 2
                    )
                    ResetSettingButton("extraBody JSON", "{}") { extraBody = "{}" }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = headersText,
                        onValueChange = { headersText = it },
                        label = { Text("Extra headers (Key: Value, one per line)") },
                        modifier = Modifier.weight(1f),
                        minLines = 2
                    )
                    ResetSettingButton("Extra headers", "empty") { headersText = "" }
                }
                ToggleRow(
                    label = "Stream responses",
                    checked = stream,
                    onChange = { stream = it },
                    onReset = { stream = true },
                    defaultSummary = "On"
                )
                ToggleRow(
                    label = "Allow insecure connections (HTTP / self-signed TLS)",
                    checked = allowInsecure,
                    onChange = { allowInsecure = it },
                    onReset = { allowInsecure = false },
                    defaultSummary = "Off"
                )
                if (allowInsecure) {
                    Text(
                        "Warning: traffic and certificates will not be verified. Only use on trusted networks.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                validationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = {
                        val built = buildProfile()
                        val problem = validate(built)
                        if (problem != null) {
                            validationError = problem
                        } else {
                            onSave(built, apiKey)
                        }
                    }) { Text("Save") }
                }
            }
        }
    }

    if (modelPickerOpen) {
        val query = modelQuery.trim()
        val filteredModels = remember(models, query) {
            filterModelNames(models, query)
        }
        Dialog(
            onDismissRequest = { modelPickerOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .heightIn(max = 680.dp),
                shape = MaterialTheme.shapes.large,
                tonalElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Choose model", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        if (query.isBlank()) {
                            "${models.size} model(s) available"
                        } else {
                            "${filteredModels.size} of ${models.size} model(s)"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = modelQuery,
                        onValueChange = { modelQuery = it },
                        label = { Text("Search models") },
                        placeholder = { Text("e.g. gpt, claude, llama, qwen") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    if (filteredModels.isEmpty()) {
                        Text(
                            "No models match “$query”.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 440.dp)) {
                        items(filteredModels, key = { it }) { option ->
                            VoiceRow(
                                title = option,
                                subtitle = if (option == model) "Current model" else "",
                                selected = option == model,
                                onClick = {
                                    model = option
                                    modelPickerOpen = false
                                    modelQuery = ""
                                }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { modelPickerOpen = false }) { Text("Close") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    onReset: (() -> Unit)? = null,
    defaultSummary: String = "Off"
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (onReset != null) {
            ResetSettingButton(label, defaultSummary, onReset = onReset)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
