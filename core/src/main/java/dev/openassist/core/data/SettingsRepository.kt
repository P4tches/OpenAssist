package dev.openassist.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.openassist.core.engine.ChatEngine
import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.SkillConfig
import dev.openassist.core.model.WakeWordConfig
import dev.openassist.core.provider.ProviderPresets
import dev.openassist.core.wake.WakeWordDetector
import dev.openassist.core.wake.WakeWordTemplate
import dev.openassist.core.wake.WakeWordTuning
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val Context.openAssistDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "openassist_settings"
)

class SettingsRepository(
    context: Context,
    private val store: DataStore<Preferences> = context.applicationContext.openAssistDataStore,
    private val secrets: SecretStore = SecretStore(context.applicationContext)
) {
    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }
    private val headersSerializer = MapSerializer(String.serializer(), String.serializer())

    private object Keys {
        val PROFILES = stringPreferencesKey("profiles_json")
        val ACTIVE_PROFILE = stringPreferencesKey("active_profile_id")
        val VOICE_REPLIES = booleanPreferencesKey("voice_replies")
        val CHIME_REPLIES = booleanPreferencesKey("chime_replies")
        val CHIME_SOUND = stringPreferencesKey("chime_sound")
        val BARGE_IN_ENABLED = booleanPreferencesKey("barge_in_enabled")
        val SPEECH_MODEL_ID = stringPreferencesKey("speech_model_id")
        val AUTO_FOLLOW_UP_ENABLED = booleanPreferencesKey("auto_follow_up_enabled")
        val ALLOW_SHELL = booleanPreferencesKey("allow_shell_commands")
        val MAX_TOOL_CALLS = intPreferencesKey("max_tool_calls")
        val HOME_DISPLAY_OLED = booleanPreferencesKey("home_display_oled")
        val HOME_DISPLAY_KIOSK = booleanPreferencesKey("home_display_kiosk")
        val SPEAKER_FOCUS_ENABLED = booleanPreferencesKey("speaker_focus_enabled")
        val MAX_TOKENS_MIGRATED_4096 = booleanPreferencesKey("max_tokens_migrated_4096")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val WAKE_WORD_PHRASE = stringPreferencesKey("wake_word_phrase")
        val WAKE_WORD_TEMPLATE = stringPreferencesKey("wake_word_template")
        val WAKE_WORDS = stringPreferencesKey("wake_words_json")
        val WAKE_WORD_SENSITIVITY = floatPreferencesKey("wake_word_sensitivity")
        val WAKE_CONTINUE_WINDOW_SECONDS = intPreferencesKey("wake_continue_window_seconds")
        val FOLLOW_UP_LISTEN_SECONDS = intPreferencesKey("follow_up_listen_seconds")
        val TTS_VOICE_NAME = stringPreferencesKey("tts_voice_name")
        val KOKORO_VOICE_NAME = stringPreferencesKey("kokoro_voice_name")
        val ON_DEVICE_VOICE_NAME = stringPreferencesKey("on_device_voice_name")
        val TTS_ENGINE = stringPreferencesKey("tts_engine")
        val TTS_DEFAULTS_MIGRATED = booleanPreferencesKey("tts_defaults_migrated_piper")
        val MCP_SERVERS = stringPreferencesKey("mcp_servers_json")
        val ALARMS_TIMERS_MCP_ENABLED = booleanPreferencesKey("alarms_timers_mcp_enabled")
        val MATH_MCP_ENABLED = booleanPreferencesKey("math_mcp_enabled")
        val AUDIO_INPUT_DEVICE = stringPreferencesKey("audio_input_device")
        val AUDIO_OUTPUT_DEVICE = stringPreferencesKey("audio_output_device")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val SETUP_MODE = stringPreferencesKey("setup_mode")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color_enabled")
        val DISABLED_ALARMS_TIMERS_TOOLS = stringPreferencesKey("disabled_alarms_timers_tools_json")
        val DISABLED_MATH_TOOLS = stringPreferencesKey("disabled_math_tools_json")
        val CONTEXT_MCP_ENABLED = booleanPreferencesKey("context_mcp_enabled")
        val DISABLED_CONTEXT_TOOLS = stringPreferencesKey("disabled_context_tools_json")
        val DEVICE_CONTROLS_MCP_ENABLED = booleanPreferencesKey("device_controls_mcp_enabled")
        val DISABLED_DEVICE_CONTROLS_TOOLS = stringPreferencesKey("disabled_device_controls_tools_json")
        val LOCATION_MCP_ENABLED = booleanPreferencesKey("location_mcp_enabled")
        val DISABLED_LOCATION_TOOLS = stringPreferencesKey("disabled_location_tools_json")
        val APP_INTENTS_MCP_ENABLED = booleanPreferencesKey("app_intents_mcp_enabled")
        val DISABLED_APP_INTENTS_TOOLS = stringPreferencesKey("disabled_app_intents_tools_json")
        val USER_NAME = stringPreferencesKey("user_name")
        val SKILLS = stringPreferencesKey("skills_json")
        val WEB_SEARCH_MCP_ENABLED = booleanPreferencesKey("web_search_mcp_enabled")
        val DISABLED_WEB_SEARCH_TOOLS = stringPreferencesKey("disabled_web_search_tools_json")
        val DEBUG_SAVE_AUDIO = booleanPreferencesKey("debug_save_audio")
    }

    val profiles: Flow<List<ProviderConfig>> = store.data.map { prefs ->
        decodeProfiles(prefs[Keys.PROFILES]).map { profile ->
            profile.copy(
                headers = loadHeaders(providerHeadersKey(profile.id), profile.headers)
            )
        }
    }

    val activeProfileId: Flow<String?> = store.data.map { it[Keys.ACTIVE_PROFILE] }

    val voiceReplies: Flow<Boolean> = store.data.map { it[Keys.VOICE_REPLIES] ?: true }

    val chimeReplies: Flow<Boolean> = store.data.map { it[Keys.CHIME_REPLIES] ?: true }

    val chimeSound: Flow<String> = store.data.map { prefs ->
        normalizeChimeSound(prefs[Keys.CHIME_SOUND])
    }

    val bargeInEnabled: Flow<Boolean> = store.data.map { it[Keys.BARGE_IN_ENABLED] ?: true }

    val speechModelId: Flow<String> = store.data.map { prefs ->
        when (val stored = prefs[Keys.SPEECH_MODEL_ID]?.takeIf { id -> id.isNotBlank() }) {
            null -> DEFAULT_SPEECH_MODEL_ID
            "tiny_en", "small_en", "medium_en",
            "small_en_us", "large_en_us" -> DEFAULT_SPEECH_MODEL_ID
            else -> stored
        }
    }

    val autoFollowUpEnabled: Flow<Boolean> = store.data.map {
        it[Keys.AUTO_FOLLOW_UP_ENABLED] ?: true
    }

    val allowShell: Flow<Boolean> = store.data.map { it[Keys.ALLOW_SHELL] ?: false }

    val maxToolCalls: Flow<Int> = store.data.map {
        (it[Keys.MAX_TOOL_CALLS] ?: DEFAULT_MAX_TOOL_CALLS)
            .coerceIn(MIN_TOOL_CALL_LIMIT, MAX_TOOL_CALL_LIMIT)
    }

    val homeDisplayOled: Flow<Boolean> = store.data.map {
        it[Keys.HOME_DISPLAY_OLED] ?: false
    }

    val homeDisplayKiosk: Flow<Boolean> = store.data.map {
        it[Keys.HOME_DISPLAY_KIOSK] ?: false
    }

    val speakerFocusEnabled: Flow<Boolean> = store.data.map {
        it[Keys.SPEAKER_FOCUS_ENABLED] ?: true
    }

    val wakeWordEnabled: Flow<Boolean> = store.data.map { it[Keys.WAKE_WORD_ENABLED] ?: false }

    val wakeWords: Flow<List<WakeWordConfig>> = store.data.map { prefs ->
        val raw = prefs[Keys.WAKE_WORDS]
        if (raw != null) {
            decodeWakeWords(raw)
        } else {
            legacyWakeWord(prefs).ifEmpty { defaultWakeWords() }
        }
    }

    val wakeWordPhrase: Flow<String> = wakeWords.map { words ->
        words.firstOrNull()?.phrase?.takeIf { it.isNotBlank() } ?: "Hey Assistant"
    }

    val wakeWordTemplate: Flow<WakeWordTemplate?> = wakeWords.map { words ->
        words.firstNotNullOfOrNull { word ->
            WakeWordTemplate.decode(word.template)
        }
    }

    val wakeWordSensitivity: Flow<Float> = store.data.map {
        it[Keys.WAKE_WORD_SENSITIVITY] ?: WakeWordDetector.DEFAULT_SENSITIVITY
    }

    val wakeContinueWindowSeconds: Flow<Int> = store.data.map {
        (it[Keys.WAKE_CONTINUE_WINDOW_SECONDS] ?: DEFAULT_WAKE_CONTINUE_WINDOW_SECONDS)
            .coerceIn(MIN_WAKE_CONTINUE_WINDOW_SECONDS, MAX_WAKE_CONTINUE_WINDOW_SECONDS)
    }

    val followUpListenSeconds: Flow<Int> = store.data.map {
        (it[Keys.FOLLOW_UP_LISTEN_SECONDS] ?: DEFAULT_FOLLOW_UP_LISTEN_SECONDS)
            .coerceIn(MIN_FOLLOW_UP_LISTEN_SECONDS, MAX_FOLLOW_UP_LISTEN_SECONDS)
    }

    val ttsVoiceName: Flow<String?> = store.data.map {
        it[Keys.TTS_VOICE_NAME]?.takeIf { name -> name.isNotBlank() }
    }

    val onDeviceVoiceName: Flow<String?> = store.data.map { prefs ->
        (prefs[Keys.ON_DEVICE_VOICE_NAME] ?: prefs[Keys.KOKORO_VOICE_NAME])
            ?.takeIf { name -> name.isNotBlank() }
    }

    val ttsEngine: Flow<String> = store.data.map { prefs ->
        normalizeTtsEngine(prefs[Keys.TTS_ENGINE])
    }

    val audioInputDevice: Flow<String?> = store.data.map {
        it[Keys.AUDIO_INPUT_DEVICE]?.takeIf { key -> key.isNotBlank() }
    }

    val audioOutputDevice: Flow<String?> = store.data.map {
        it[Keys.AUDIO_OUTPUT_DEVICE]?.takeIf { key -> key.isNotBlank() }
    }

    val onboardingCompleted: Flow<Boolean> = store.data.map {
        it[Keys.ONBOARDING_COMPLETED] ?: false
    }

    val setupMode: Flow<String?> = store.data.map {
        it[Keys.SETUP_MODE]?.takeIf { mode -> mode.isNotBlank() }
    }

    val themeMode: Flow<String> = store.data.map { prefs ->
        normalizeThemeMode(prefs[Keys.THEME_MODE])
    }

    val dynamicColorEnabled: Flow<Boolean> = store.data.map {
        it[Keys.DYNAMIC_COLOR] ?: true
    }

    val mcpServers: Flow<List<McpServerConfig>> = store.data.map { prefs ->
        decodeMcpServers(prefs[Keys.MCP_SERVERS]).map { server ->
            server.copy(
                headers = loadHeaders(mcpHeadersKey(server.id), server.headers)
            )
        }
    }

    val alarmsTimersMcpEnabled: Flow<Boolean> = store.data.map {
        it[Keys.ALARMS_TIMERS_MCP_ENABLED] ?: true
    }

    val mathMcpEnabled: Flow<Boolean> = store.data.map {
        it[Keys.MATH_MCP_ENABLED] ?: true
    }

    val disabledAlarmsTimersTools: Flow<List<String>> = store.data.map { prefs ->
        decodeStringList(prefs[Keys.DISABLED_ALARMS_TIMERS_TOOLS])
    }

    val disabledMathTools: Flow<List<String>> = store.data.map { prefs ->
        decodeStringList(prefs[Keys.DISABLED_MATH_TOOLS])
    }

    val contextMcpEnabled: Flow<Boolean> = store.data.map {
        it[Keys.CONTEXT_MCP_ENABLED] ?: true
    }

    val disabledContextTools: Flow<List<String>> = store.data.map { prefs ->
        decodeStringList(prefs[Keys.DISABLED_CONTEXT_TOOLS])
    }

    val deviceControlsMcpEnabled: Flow<Boolean> = store.data.map {
        it[Keys.DEVICE_CONTROLS_MCP_ENABLED] ?: true
    }

    val disabledDeviceControlsTools: Flow<List<String>> = store.data.map { prefs ->
        decodeStringList(prefs[Keys.DISABLED_DEVICE_CONTROLS_TOOLS])
    }

    /** Opt-in: location MCP is disabled by default. */
    val locationMcpEnabled: Flow<Boolean> = store.data.map {
        it[Keys.LOCATION_MCP_ENABLED] ?: false
    }

    val disabledLocationTools: Flow<List<String>> = store.data.map { prefs ->
        decodeStringList(prefs[Keys.DISABLED_LOCATION_TOOLS])
    }

    val appIntentsMcpEnabled: Flow<Boolean> = store.data.map {
        it[Keys.APP_INTENTS_MCP_ENABLED] ?: true
    }

    val disabledAppIntentsTools: Flow<List<String>> = store.data.map { prefs ->
        decodeStringList(prefs[Keys.DISABLED_APP_INTENTS_TOOLS])
    }

    val userName: Flow<String> = store.data.map { prefs ->
        prefs[Keys.USER_NAME]?.trim().orEmpty()
    }

    val skills: Flow<List<SkillConfig>> = store.data.map { prefs ->
        decodeSkills(prefs[Keys.SKILLS])
    }

    val webSearchMcpEnabled: Flow<Boolean> = store.data.map {
        it[Keys.WEB_SEARCH_MCP_ENABLED] ?: true
    }

    val disabledWebSearchTools: Flow<List<String>> = store.data.map { prefs ->
        decodeStringList(prefs[Keys.DISABLED_WEB_SEARCH_TOOLS])
    }

    val debugSaveAudio: Flow<Boolean> = store.data.map {
        it[Keys.DEBUG_SAVE_AUDIO] ?: false
    }

    private fun decodeWakeWords(raw: String?): List<WakeWordConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(WakeWordConfig.serializer()), raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun legacyWakeWord(prefs: Preferences): List<WakeWordConfig> {
        val template = prefs[Keys.WAKE_WORD_TEMPLATE]?.takeIf { it.isNotBlank() } ?: return emptyList()
        val phrase = prefs[Keys.WAKE_WORD_PHRASE]?.takeIf { it.isNotBlank() } ?: "Hey Assistant"
        return listOf(
            WakeWordConfig(
                id = "legacy",
                phrase = phrase,
                template = template
            )
        )
    }

    private fun decodeStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(String.serializer()), raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeStringList(values: Collection<String>): String =
        json.encodeToString(ListSerializer(String.serializer()), normalizeDisabledTools(values))

    private fun decodeSkills(raw: String?): List<SkillConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(SkillConfig.serializer()), raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun decodeMcpServers(raw: String?): List<McpServerConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            array.mapNotNull { element ->
                try {
                    val obj = element.jsonObject
                    val legacyTransport = obj["transport"]?.jsonPrimitive?.contentOrNull
                    if (legacyTransport == "STDIO") return@mapNotNull null
                    json.decodeFromJsonElement(McpServerConfig.serializer(), element)
                } catch (_: Exception) {
                    null
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun decodeProfiles(raw: String?): List<ProviderConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(ProviderConfig.serializer()), raw)
                .map { profile ->
                    if (profile.systemPromptCustom) {
                        profile
                    } else {
                        profile.copy(systemPrompt = ProviderConfig.DEFAULT_SYSTEM_PROMPT)
                    }
                }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun saveProfile(profile: ProviderConfig, apiKey: String?) {
        val normalizedHeaders = profile.headers.filterKeys { it.isNotBlank() }
        val cleaned = profile.copy(
            name = profile.name.trim(),
            baseUrl = profile.baseUrl.trim(),
            model = profile.model.trim(),
            systemPrompt = if (profile.systemPromptCustom) {
                profile.systemPrompt
            } else {
                ProviderConfig.DEFAULT_SYSTEM_PROMPT
            },
            headers = emptyMap()
        )
        val current = profiles.first()
        val updated = current.filterNot { it.id == cleaned.id } + cleaned
        store.edit { prefs ->
            prefs[Keys.PROFILES] = encodeProfilesForStorage(updated)
            if (prefs[Keys.ACTIVE_PROFILE].isNullOrBlank()) {
                prefs[Keys.ACTIVE_PROFILE] = cleaned.id
            }
        }
        saveHeaders(providerHeadersKey(cleaned.id), normalizedHeaders)
        if (apiKey != null) secrets.set(cleaned.id, apiKey)
    }

    suspend fun deleteProfile(profileId: String) {
        val updated = profiles.first().filterNot { it.id == profileId }
        store.edit { prefs ->
            prefs[Keys.PROFILES] = encodeProfilesForStorage(updated)
            if (prefs[Keys.ACTIVE_PROFILE] == profileId) {
                if (updated.isEmpty()) prefs.remove(Keys.ACTIVE_PROFILE)
                else prefs[Keys.ACTIVE_PROFILE] = updated.first().id
            }
        }
        secrets.delete(profileId)
        secrets.delete(providerHeadersKey(profileId))
    }

    suspend fun setActiveProfile(profileId: String) {
        store.edit { prefs -> prefs[Keys.ACTIVE_PROFILE] = profileId }
    }

    suspend fun setVoiceReplies(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.VOICE_REPLIES] = enabled }
    }

    suspend fun setChimeReplies(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.CHIME_REPLIES] = enabled }
    }

    suspend fun setChimeSound(sound: String) {
        store.edit { prefs -> prefs[Keys.CHIME_SOUND] = normalizeChimeSound(sound) }
    }

    suspend fun setBargeInEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.BARGE_IN_ENABLED] = enabled }
    }

    suspend fun setSpeechModelId(modelId: String) {
        store.edit { prefs -> prefs[Keys.SPEECH_MODEL_ID] = modelId.trim().ifBlank { DEFAULT_SPEECH_MODEL_ID } }
    }

    suspend fun setAutoFollowUpEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.AUTO_FOLLOW_UP_ENABLED] = enabled }
    }

    suspend fun setAllowShell(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.ALLOW_SHELL] = enabled }
    }

    suspend fun setMaxToolCalls(count: Int) {
        store.edit { prefs ->
            prefs[Keys.MAX_TOOL_CALLS] = count.coerceIn(MIN_TOOL_CALL_LIMIT, MAX_TOOL_CALL_LIMIT)
        }
    }

    suspend fun setHomeDisplayOled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.HOME_DISPLAY_OLED] = enabled }
    }

    suspend fun setHomeDisplayKiosk(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.HOME_DISPLAY_KIOSK] = enabled }
    }

    suspend fun setSpeakerFocusEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.SPEAKER_FOCUS_ENABLED] = enabled }
    }

    suspend fun setWakeWordEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.WAKE_WORD_ENABLED] = enabled }
    }

    suspend fun saveWakeWord(word: WakeWordConfig) {
        val cleaned = word.copy(
            phrase = word.phrase.trim().ifBlank { "Hey Assistant" },
            template = word.template.trim(),
            threshold = word.threshold?.coerceIn(
                WakeWordTuning.MIN_THRESHOLD,
                WakeWordTuning.MAX_THRESHOLD
            )
        )
        val updated = wakeWords.first().filterNot { it.id == cleaned.id } + cleaned
        store.edit { prefs ->
            prefs[Keys.WAKE_WORDS] = json.encodeToString(
                ListSerializer(WakeWordConfig.serializer()), updated
            )
            prefs.remove(Keys.WAKE_WORD_PHRASE)
            prefs.remove(Keys.WAKE_WORD_TEMPLATE)
        }
    }

    suspend fun updateWakeWordPhrase(id: String, phrase: String) {
        val cleanedPhrase = phrase.trim().ifBlank { "Hey Assistant" }
        val updated = wakeWords.first().map { word ->
            if (word.id == id) {
                word.copy(
                    phrase = cleanedPhrase,
                    // A threshold tuned for the old phrase does not apply to a new one.
                    threshold = if (word.phrase.trim() == cleanedPhrase) word.threshold else null
                )
            } else {
                word
            }
        }
        store.edit { prefs ->
            prefs[Keys.WAKE_WORDS] = json.encodeToString(
                ListSerializer(WakeWordConfig.serializer()), updated
            )
            prefs.remove(Keys.WAKE_WORD_PHRASE)
            prefs.remove(Keys.WAKE_WORD_TEMPLATE)
        }
    }

    suspend fun setWakeWordThreshold(id: String, threshold: Float?) {
        val cleaned = threshold?.coerceIn(
            WakeWordTuning.MIN_THRESHOLD,
            WakeWordTuning.MAX_THRESHOLD
        )
        val updated = wakeWords.first().map { word ->
            if (word.id == id) word.copy(threshold = cleaned) else word
        }
        store.edit { prefs ->
            prefs[Keys.WAKE_WORDS] = json.encodeToString(
                ListSerializer(WakeWordConfig.serializer()), updated
            )
            prefs.remove(Keys.WAKE_WORD_PHRASE)
            prefs.remove(Keys.WAKE_WORD_TEMPLATE)
        }
    }

    suspend fun deleteWakeWord(id: String) {
        val updated = wakeWords.first().filterNot { it.id == id }
        store.edit { prefs ->
            prefs[Keys.WAKE_WORDS] = json.encodeToString(
                ListSerializer(WakeWordConfig.serializer()), updated
            )
            prefs.remove(Keys.WAKE_WORD_PHRASE)
            prefs.remove(Keys.WAKE_WORD_TEMPLATE)
        }
    }

    suspend fun clearWakeWords() {
        store.edit { prefs ->
            prefs[Keys.WAKE_WORDS] = "[]"
            prefs.remove(Keys.WAKE_WORD_PHRASE)
            prefs.remove(Keys.WAKE_WORD_TEMPLATE)
        }
    }

    suspend fun resetWakeWords() {
        store.edit { prefs ->
            prefs.remove(Keys.WAKE_WORDS)
            prefs.remove(Keys.WAKE_WORD_PHRASE)
            prefs.remove(Keys.WAKE_WORD_TEMPLATE)
        }
    }

    suspend fun setWakeWordSensitivity(sensitivity: Float) {
        store.edit { prefs ->
            prefs[Keys.WAKE_WORD_SENSITIVITY] = sensitivity.coerceIn(0f, 1f)
        }
    }

    suspend fun setWakeContinueWindowSeconds(seconds: Int) {
        store.edit { prefs ->
            prefs[Keys.WAKE_CONTINUE_WINDOW_SECONDS] =
                seconds.coerceIn(MIN_WAKE_CONTINUE_WINDOW_SECONDS, MAX_WAKE_CONTINUE_WINDOW_SECONDS)
        }
    }

    suspend fun setFollowUpListenSeconds(seconds: Int) {
        store.edit { prefs ->
            prefs[Keys.FOLLOW_UP_LISTEN_SECONDS] =
                seconds.coerceIn(MIN_FOLLOW_UP_LISTEN_SECONDS, MAX_FOLLOW_UP_LISTEN_SECONDS)
        }
    }

    suspend fun setTtsVoiceName(voiceName: String?) {
        store.edit { prefs ->
            if (voiceName.isNullOrBlank()) prefs.remove(Keys.TTS_VOICE_NAME)
            else prefs[Keys.TTS_VOICE_NAME] = voiceName
        }
    }

    suspend fun setOnDeviceVoiceName(voiceName: String?) {
        store.edit { prefs ->
            prefs.remove(Keys.KOKORO_VOICE_NAME)
            if (voiceName.isNullOrBlank()) prefs.remove(Keys.ON_DEVICE_VOICE_NAME)
            else prefs[Keys.ON_DEVICE_VOICE_NAME] = voiceName
        }
    }

    suspend fun setTtsEngine(engine: String) {
        store.edit { prefs ->
            prefs[Keys.TTS_ENGINE] = normalizeTtsEngine(engine)
        }
    }

    suspend fun setDebugSaveAudio(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.DEBUG_SAVE_AUDIO] = enabled }
    }

    suspend fun setAudioInputDevice(deviceKey: String?) {
        store.edit { prefs ->
            if (deviceKey.isNullOrBlank()) prefs.remove(Keys.AUDIO_INPUT_DEVICE)
            else prefs[Keys.AUDIO_INPUT_DEVICE] = deviceKey
        }
    }

    suspend fun setAudioOutputDevice(deviceKey: String?) {
        store.edit { prefs ->
            if (deviceKey.isNullOrBlank()) prefs.remove(Keys.AUDIO_OUTPUT_DEVICE)
            else prefs[Keys.AUDIO_OUTPUT_DEVICE] = deviceKey
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        store.edit { prefs -> prefs[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setSetupMode(mode: String) {
        store.edit { prefs -> prefs[Keys.SETUP_MODE] = mode }
    }

    suspend fun setThemeMode(mode: String) {
        store.edit { prefs -> prefs[Keys.THEME_MODE] = normalizeThemeMode(mode) }
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun saveMcpServer(server: McpServerConfig) {
        val normalizedHeaders = server.headers.filterKeys { it.isNotBlank() }
        val cleaned = server.copy(
            name = server.name.trim(),
            url = server.url.trim(),
            clientId = server.clientId.trim(),
            oauthScopes = server.oauthScopes.trim(),
            authorizationServer = server.authorizationServer.trim(),
            headers = emptyMap()
        )
        val updated = mcpServers.first().filterNot { it.id == cleaned.id } + cleaned
        store.edit { prefs ->
            prefs[Keys.MCP_SERVERS] = encodeMcpServersForStorage(updated)
        }
        saveHeaders(mcpHeadersKey(cleaned.id), normalizedHeaders)
    }

    suspend fun deleteMcpServer(serverId: String) {
        val updated = mcpServers.first().filterNot { it.id == serverId }
        store.edit { prefs ->
            prefs[Keys.MCP_SERVERS] = encodeMcpServersForStorage(updated)
        }
        secrets.delete(mcpHeadersKey(serverId))
    }

    suspend fun setAlarmsTimersMcpEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.ALARMS_TIMERS_MCP_ENABLED] = enabled }
    }

    suspend fun setMathMcpEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.MATH_MCP_ENABLED] = enabled }
    }

    suspend fun setMcpServerEnabled(serverId: String, enabled: Boolean) {
        val updated = mcpServers.first().map { server ->
            if (server.id == serverId) server.copy(enabled = enabled) else server
        }
        store.edit { prefs ->
            prefs[Keys.MCP_SERVERS] = encodeMcpServersForStorage(updated)
        }
    }

    suspend fun setMcpServerDisabledTools(serverId: String, disabledTools: Collection<String>) {
        val updated = mcpServers.first().map { server ->
            if (server.id == serverId) {
                server.copy(disabledTools = normalizeDisabledTools(disabledTools))
            } else {
                server
            }
        }
        store.edit { prefs ->
            prefs[Keys.MCP_SERVERS] = encodeMcpServersForStorage(updated)
        }
    }

    suspend fun setAlarmsTimersMcpDisabledTools(disabledTools: Collection<String>) {
        store.edit { prefs ->
            prefs[Keys.DISABLED_ALARMS_TIMERS_TOOLS] = encodeStringList(disabledTools)
        }
    }

    suspend fun setMathMcpDisabledTools(disabledTools: Collection<String>) {
        store.edit { prefs ->
            prefs[Keys.DISABLED_MATH_TOOLS] = encodeStringList(disabledTools)
        }
    }

    suspend fun setContextMcpEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.CONTEXT_MCP_ENABLED] = enabled }
    }

    suspend fun setContextMcpDisabledTools(disabledTools: Collection<String>) {
        store.edit { prefs ->
            prefs[Keys.DISABLED_CONTEXT_TOOLS] = encodeStringList(disabledTools)
        }
    }

    suspend fun setDeviceControlsMcpEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.DEVICE_CONTROLS_MCP_ENABLED] = enabled }
    }

    suspend fun setDeviceControlsMcpDisabledTools(disabledTools: Collection<String>) {
        store.edit { prefs ->
            prefs[Keys.DISABLED_DEVICE_CONTROLS_TOOLS] = encodeStringList(disabledTools)
        }
    }

    suspend fun setLocationMcpEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.LOCATION_MCP_ENABLED] = enabled }
    }

    suspend fun setLocationMcpDisabledTools(disabledTools: Collection<String>) {
        store.edit { prefs ->
            prefs[Keys.DISABLED_LOCATION_TOOLS] = encodeStringList(disabledTools)
        }
    }

    suspend fun setAppIntentsMcpEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.APP_INTENTS_MCP_ENABLED] = enabled }
    }

    suspend fun setAppIntentsMcpDisabledTools(disabledTools: Collection<String>) {
        store.edit { prefs ->
            prefs[Keys.DISABLED_APP_INTENTS_TOOLS] = encodeStringList(disabledTools)
        }
    }

    suspend fun setUserName(name: String) {
        store.edit { prefs ->
            val cleaned = name.trim()
            if (cleaned.isBlank()) prefs.remove(Keys.USER_NAME)
            else prefs[Keys.USER_NAME] = cleaned
        }
    }

    suspend fun saveSkill(skill: SkillConfig) {
        val cleaned = skill.copy(
            name = skill.name.trim(),
            description = skill.description.trim(),
            instructions = skill.instructions.trim()
        )
        val updated = skills.first().filterNot { it.id == cleaned.id } + cleaned
        store.edit { prefs ->
            prefs[Keys.SKILLS] = json.encodeToString(
                ListSerializer(SkillConfig.serializer()), updated
            )
        }
    }

    suspend fun deleteSkill(skillId: String) {
        val updated = skills.first().filterNot { it.id == skillId }
        store.edit { prefs ->
            prefs[Keys.SKILLS] = json.encodeToString(
                ListSerializer(SkillConfig.serializer()), updated
            )
        }
    }

    suspend fun setSkillEnabled(skillId: String, enabled: Boolean) {
        val updated = skills.first().map { skill ->
            if (skill.id == skillId) skill.copy(enabled = enabled) else skill
        }
        store.edit { prefs ->
            prefs[Keys.SKILLS] = json.encodeToString(
                ListSerializer(SkillConfig.serializer()), updated
            )
        }
    }

    suspend fun setWebSearchMcpEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[Keys.WEB_SEARCH_MCP_ENABLED] = enabled }
    }

    suspend fun setWebSearchMcpDisabledTools(disabledTools: Collection<String>) {
        store.edit { prefs ->
            prefs[Keys.DISABLED_WEB_SEARCH_TOOLS] = encodeStringList(disabledTools)
        }
    }

    /** One-time move to Piper as the default on-device TTS engine. */
    suspend fun migrateTtsDefaults() {
        if (store.data.first()[Keys.TTS_DEFAULTS_MIGRATED] == true) return
        store.edit { prefs ->
            val stored = prefs[Keys.TTS_ENGINE]
            if (stored.isNullOrBlank() || stored == TTS_ENGINE_KOKORO) {
                prefs[Keys.TTS_ENGINE] = TTS_ENGINE_PIPER
            }
            prefs[Keys.TTS_DEFAULTS_MIGRATED] = true
        }
    }

    /** One-time migration from the old 1024 default to the new 4096 default. */
    suspend fun migrateLegacyMaxTokens() {
        if (store.data.first()[Keys.MAX_TOKENS_MIGRATED_4096] == true) return
        val current = profiles.first()
        val updated = current.map { profile ->
            if (profile.maxTokens == ProviderConfig.LEGACY_DEFAULT_MAX_TOKENS) {
                profile.copy(maxTokens = 4096)
            } else {
                profile
            }
        }
        store.edit { prefs ->
            if (updated != current) {
                prefs[Keys.PROFILES] = encodeProfilesForStorage(updated)
            }
            prefs[Keys.MAX_TOKENS_MIGRATED_4096] = true
        }
    }

    /** Move legacy plaintext provider/MCP headers into the Android Keystore-backed store. */
    suspend fun migrateLegacyHeaders() {
        val prefs = store.data.first()
        val rawProfiles = decodeProfiles(prefs[Keys.PROFILES])
        val rawMcpServers = decodeMcpServers(prefs[Keys.MCP_SERVERS])
        val legacyProfiles = rawProfiles.filter { it.headers.isNotEmpty() }
        val legacyMcp = rawMcpServers.filter { it.headers.isNotEmpty() }
        if (legacyProfiles.isEmpty() && legacyMcp.isEmpty()) return
        for (profile in legacyProfiles) {
            val key = providerHeadersKey(profile.id)
            if (secrets.get(key) == null) saveHeaders(key, profile.headers)
        }
        for (server in legacyMcp) {
            val key = mcpHeadersKey(server.id)
            if (secrets.get(key) == null) saveHeaders(key, server.headers)
        }
        store.edit { prefs ->
            if (legacyProfiles.isNotEmpty()) {
                prefs[Keys.PROFILES] = encodeProfilesForStorage(rawProfiles)
            }
            if (legacyMcp.isNotEmpty()) {
                prefs[Keys.MCP_SERVERS] = encodeMcpServersForStorage(rawMcpServers)
            }
        }
    }

    private fun providerHeadersKey(id: String) = "headers_provider_$id"
    private fun mcpHeadersKey(id: String) = "headers_mcp_$id"

    private fun loadHeaders(key: String, legacy: Map<String, String>): Map<String, String> {
        val stored = secrets.get(key) ?: return legacy
        return try {
            json.decodeFromString(headersSerializer, stored)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun saveHeaders(key: String, headers: Map<String, String>) {
        if (headers.isEmpty()) {
            secrets.delete(key)
        } else {
            secrets.set(key, json.encodeToString(headersSerializer, headers))
        }
    }

    private fun encodeProfilesForStorage(profiles: List<ProviderConfig>): String =
        json.encodeToString(
            ListSerializer(ProviderConfig.serializer()),
            profiles.map { it.copy(headers = emptyMap()) }
        )

    private fun encodeMcpServersForStorage(servers: List<McpServerConfig>): String =
        json.encodeToString(
            ListSerializer(McpServerConfig.serializer()),
            servers.map { it.copy(headers = emptyMap()) }
        )

    fun getApiKey(profileId: String): String = secrets.get(profileId).orEmpty()

    companion object {
        const val DEFAULT_SPEECH_MODEL_ID = "xasr_zh_en_480ms"
        const val DEFAULT_MAX_TOOL_CALLS = ChatEngine.DEFAULT_MAX_TOOL_CALLS
        const val MIN_TOOL_CALL_LIMIT = 1
        const val MAX_TOOL_CALL_LIMIT = 100
        const val DEFAULT_WAKE_CONTINUE_WINDOW_SECONDS = 60
        const val MIN_WAKE_CONTINUE_WINDOW_SECONDS = 15
        const val MAX_WAKE_CONTINUE_WINDOW_SECONDS = 600
        const val DEFAULT_FOLLOW_UP_LISTEN_SECONDS = 3
        const val MIN_FOLLOW_UP_LISTEN_SECONDS = 1
        const val MAX_FOLLOW_UP_LISTEN_SECONDS = 60
        const val TTS_ENGINE_SYSTEM = "system"
        const val TTS_ENGINE_PIPER = "piper"
        const val TTS_ENGINE_KITTEN = "kitten"
        const val TTS_ENGINE_KOKORO = "kokoro"
        const val SETUP_MODE_PHONE = "phone"
        const val SETUP_MODE_HOME = "home"
        const val THEME_MODE_AUTO = "auto"
        const val THEME_MODE_LIGHT = "light"
        const val THEME_MODE_DARK = "dark"
        const val CHIME_SOUND_DING = "ding"
        const val CHIME_SOUND_BONG = "bong"
        const val CHIME_SOUND_DING_BONG = "ding_bong"
        const val DEFAULT_CHIME_SOUND = CHIME_SOUND_DING_BONG

        /** Default wake phrases for a fresh install; persisted once the user edits the list. */
        fun defaultWakeWords(): List<WakeWordConfig> = listOf(
            WakeWordConfig(id = "default-hey", phrase = "Hey Assistant"),
            WakeWordConfig(id = "default-okay", phrase = "Okay Assistant")
        )

        fun normalizeTtsEngine(engine: String?): String = when (engine) {
            TTS_ENGINE_SYSTEM,
            TTS_ENGINE_PIPER,
            TTS_ENGINE_KITTEN,
            TTS_ENGINE_KOKORO -> engine
            else -> TTS_ENGINE_PIPER
        }

        fun normalizeThemeMode(mode: String?): String = when (mode) {
            THEME_MODE_LIGHT, THEME_MODE_DARK, THEME_MODE_AUTO -> mode
            else -> THEME_MODE_AUTO
        }

        fun normalizeChimeSound(sound: String?): String = when (sound) {
            CHIME_SOUND_DING, CHIME_SOUND_BONG, CHIME_SOUND_DING_BONG -> sound
            else -> DEFAULT_CHIME_SOUND
        }

        fun normalizeDisabledTools(values: Collection<String>): List<String> = values
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    fun newProfile(): ProviderConfig = ProviderPresets.defaultPreset().applyTo(
        ProviderConfig(
            id = UUID.randomUUID().toString(),
            name = "",
            model = "",
            extraBody = "{}"
        )
    )

    fun newMcpServer(): McpServerConfig = McpServerConfig(
        id = UUID.randomUUID().toString(),
        name = "",
        url = "https://"
    )

    fun newSkill(): SkillConfig = SkillConfig(id = UUID.randomUUID().toString())
}
