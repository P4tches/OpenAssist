package dev.openassist.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import dev.openassist.core.data.ConversationRepository
import dev.openassist.core.data.SecretCipher
import dev.openassist.core.data.SecretStore
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.data.db.AppDatabase
import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.SkillConfig
import dev.openassist.core.model.WakeWordConfig
import dev.openassist.core.wake.WakeWordTuning
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DataLayerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun conversationRepositoryStoresRenamesFiltersAndDeletes() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = ConversationRepository(context, db)
            val thread = repo.createThread("profile-1")
            assertEquals("New chat", thread.title)

            val userMessage = repo.addMessage(thread.id, "user", "  What is   the weather?  ")
            repo.addMessage(thread.id, "assistant", "   ")
            repo.renameThreadIfNeeded(thread.id, "  What is   the weather?  ")

            val updated = repo.mostRecentThread()!!
            assertEquals("What is the weather?", updated.title)
            val loaded = repo.loadChatMessages(thread.id)
            assertEquals(1, loaded.size)
            assertEquals("user", loaded.single().role)
            assertEquals("  What is   the weather?  ", loaded.single().content)

            repo.updateMessage(userMessage.id, "edited")
            assertEquals("edited", repo.loadChatMessages(thread.id).single().content)

            repo.deleteMessage(userMessage.id)
            assertTrue(repo.loadChatMessages(thread.id).isEmpty())
            repo.deleteThread(thread.id)
            assertFalse(repo.hasThread(thread.id))
        } finally {
            db.close()
        }
    }

    @Test
    fun `settings repository persists appearance interface and tool settings`() = runBlocking {
        withSettings { settings, store ->
            assertFalse(settings.onboardingCompleted.first())
            assertFalse(settings.allowShell.first())
            assertEquals(SettingsRepository.THEME_MODE_AUTO, settings.themeMode.first())
            assertTrue(settings.dynamicColorEnabled.first())
            settings.setDynamicColorEnabled(false)
            assertFalse(settings.dynamicColorEnabled.first())
            settings.setDynamicColorEnabled(true)
            settings.setThemeMode("bogus")
            assertEquals(SettingsRepository.THEME_MODE_AUTO, settings.themeMode.first())
            settings.setThemeMode(SettingsRepository.THEME_MODE_DARK)
            assertEquals(SettingsRepository.THEME_MODE_DARK, settings.themeMode.first())
            settings.setThemeMode(SettingsRepository.THEME_MODE_LIGHT)
            assertEquals(SettingsRepository.THEME_MODE_LIGHT, settings.themeMode.first())

            assertEquals(SettingsRepository.DEFAULT_MAX_TOOL_CALLS, settings.maxToolCalls.first())
            settings.setMaxToolCalls(35)
            assertEquals(35, settings.maxToolCalls.first())
            settings.setMaxToolCalls(0)
            assertEquals(SettingsRepository.MIN_TOOL_CALL_LIMIT, settings.maxToolCalls.first())
            settings.setMaxToolCalls(500)
            assertEquals(SettingsRepository.MAX_TOOL_CALL_LIMIT, settings.maxToolCalls.first())
            settings.setMaxToolCalls(SettingsRepository.DEFAULT_MAX_TOOL_CALLS)

            assertFalse(settings.homeDisplayOled.first())
            settings.setHomeDisplayOled(true)
            assertTrue(settings.homeDisplayOled.first())
            assertFalse(settings.homeDisplayKiosk.first())
            settings.setHomeDisplayKiosk(true)
            assertTrue(settings.homeDisplayKiosk.first())
            assertTrue(settings.speakerFocusEnabled.first())
            settings.setSpeakerFocusEnabled(false)
            assertFalse(settings.speakerFocusEnabled.first())
            settings.setSpeakerFocusEnabled(true)

            settings.setOnboardingCompleted(true)
            assertTrue(settings.onboardingCompleted.first())
            settings.setSetupMode(SettingsRepository.SETUP_MODE_HOME)
            assertEquals(SettingsRepository.SETUP_MODE_HOME, settings.setupMode.first())
            settings.setSetupMode(SettingsRepository.SETUP_MODE_PHONE)
            assertEquals(SettingsRepository.SETUP_MODE_PHONE, settings.setupMode.first())
            settings.setSetupMode(SettingsRepository.SETUP_MODE_HOME)

            settings.setAlarmsTimersMcpDisabledTools(
                listOf(" set_timer ", "set_alarm", "set_alarm", "")
            )
            assertEquals(
                listOf("set_alarm", "set_timer"),
                settings.disabledAlarmsTimersTools.first()
            )
            settings.setMathMcpDisabledTools(listOf("calculate"))
            assertEquals(listOf("calculate"), settings.disabledMathTools.first())

            settings.setContextMcpEnabled(false)
            assertFalse(settings.contextMcpEnabled.first())
            settings.setContextMcpDisabledTools(listOf(" get_timezone ", "get_device_context", "get_timezone"))
            assertEquals(
                listOf("get_device_context", "get_timezone"),
                settings.disabledContextTools.first()
            )
            settings.setUserName("  Alex  ")
            assertEquals("Alex", settings.userName.first())
            settings.setUserName("   ")
            assertEquals("", settings.userName.first())

            settings.setDeviceControlsMcpEnabled(false)
            assertFalse(settings.deviceControlsMcpEnabled.first())
            settings.setDeviceControlsMcpDisabledTools(listOf(" set_volume ", "get_volume", "set_volume"))
            assertEquals(
                listOf("get_volume", "set_volume"),
                settings.disabledDeviceControlsTools.first()
            )

            assertFalse(settings.locationMcpEnabled.first())
            settings.setLocationMcpEnabled(true)
            assertTrue(settings.locationMcpEnabled.first())
            settings.setLocationMcpDisabledTools(listOf(" get_current_location "))
            assertEquals(listOf("get_current_location"), settings.disabledLocationTools.first())

            assertTrue(settings.appIntentsMcpEnabled.first())
            settings.setAppIntentsMcpEnabled(false)
            assertFalse(settings.appIntentsMcpEnabled.first())
            settings.setAppIntentsMcpDisabledTools(listOf(" send_app_intent ", "search_apps"))
            assertEquals(
                listOf("search_apps", "send_app_intent"),
                settings.disabledAppIntentsTools.first()
            )

            assertTrue(settings.webSearchMcpEnabled.first())
            settings.setWebSearchMcpEnabled(false)
            assertFalse(settings.webSearchMcpEnabled.first())
            settings.setWebSearchMcpDisabledTools(listOf(" web_search "))
            assertEquals(listOf("web_search"), settings.disabledWebSearchTools.first())

            settings.saveMcpServer(
                McpServerConfig(
                    id = "srv",
                    name = "Demo",
                    url = "https://example.com/mcp",
                    disabledTools = listOf("echo"),
                    headers = mapOf("X-Api-Key" to "mcp-header-secret")
                )
            )
            assertEquals(listOf("echo"), settings.mcpServers.first().single().disabledTools)
            assertEquals(
                mapOf("X-Api-Key" to "mcp-header-secret"),
                settings.mcpServers.first().single().headers
            )
            val rawDataStore = store.data.first().asMap().values.joinToString("\n") { it.toString() }
            assertFalse(rawDataStore.contains("mcp-header-secret"))
            settings.setMcpServerDisabledTools("srv", listOf(" beta ", "alpha", "beta"))
            assertEquals(
                listOf("alpha", "beta"),
                settings.mcpServers.first().single().disabledTools
            )
            settings.setMcpServerEnabled("srv", false)
            assertFalse(settings.mcpServers.first().single().enabled)
            settings.deleteMcpServer("srv")
            assertTrue(settings.mcpServers.first().isEmpty())
        }
    }

    @Test
    fun `settings repository persists profiles skills and wake words`() = runBlocking {
        withSettings { settings, store ->
            val profile = ProviderConfig(
                id = "profile-test",
                name = "Local",
                baseUrl = "https://example.com/v1",
                model = "model",
                headers = mapOf("X-Provider-Key" to "provider-header-secret")
            )
            settings.saveProfile(profile, null)
            assertEquals("profile-test", settings.activeProfileId.first())
            assertEquals("Local", settings.profiles.first().single().displayName)
            assertEquals(
                mapOf("X-Provider-Key" to "provider-header-secret"),
                settings.profiles.first().single().headers
            )
            val rawProfileStore = store.data.first().asMap().values.joinToString("\n") { it.toString() }
            assertFalse(rawProfileStore.contains("provider-header-secret"))
            settings.deleteProfile("profile-test")
            assertTrue(settings.profiles.first().isEmpty())
            assertNull(settings.activeProfileId.first())

            val defaultPromptProfile = ProviderConfig(
                id = "default-prompt",
                name = "Default prompt",
                baseUrl = "https://example.com/v1",
                model = "model",
                systemPrompt = "old default prompt"
            )
            settings.saveProfile(defaultPromptProfile, null)
            val storedDefault = settings.profiles.first().first { it.id == "default-prompt" }
            assertEquals(ProviderConfig.DEFAULT_SYSTEM_PROMPT, storedDefault.systemPrompt)
            assertFalse(storedDefault.systemPromptCustom)
            settings.deleteProfile("default-prompt")

            val customPromptProfile = ProviderConfig(
                id = "custom-prompt",
                name = "Custom prompt",
                baseUrl = "https://example.com/v1",
                model = "model",
                systemPrompt = "My custom prompt",
                systemPromptCustom = true
            )
            settings.saveProfile(customPromptProfile, null)
            val storedCustom = settings.profiles.first().first { it.id == "custom-prompt" }
            assertEquals("My custom prompt", storedCustom.systemPrompt)
            assertTrue(storedCustom.systemPromptCustom)
            settings.deleteProfile("custom-prompt")
            assertTrue(settings.profiles.first().isEmpty())

            val skill = SkillConfig(
                id = "skill-test",
                name = "  Meal Planner  ",
                description = "  Weekly meal plans  ",
                instructions = "  Give a 7-day plan.  "
            )
            settings.saveSkill(skill)
            val savedSkill = settings.skills.first().single()
            assertEquals("Meal Planner", savedSkill.name)
            assertEquals("Weekly meal plans", savedSkill.description)
            assertEquals("Give a 7-day plan.", savedSkill.instructions)
            settings.setSkillEnabled("skill-test", false)
            assertFalse(settings.skills.first().single().enabled)
            settings.deleteSkill("skill-test")
            assertTrue(settings.skills.first().isEmpty())

            assertEquals(
                listOf("Hey Assistant", "Okay Assistant"),
                settings.wakeWords.first().map { it.phrase }
            )
            settings.clearWakeWords()
            assertTrue(settings.wakeWords.first().isEmpty())
            settings.resetWakeWords()
            assertEquals(
                listOf("Hey Assistant", "Okay Assistant"),
                settings.wakeWords.first().map { it.phrase }
            )
            settings.clearWakeWords()
            settings.saveWakeWord(WakeWordConfig(id = "w1", phrase = "  Hey Assistant  ", template = "abc"))
            settings.saveWakeWord(WakeWordConfig(id = "w2", phrase = "OK Assistant", template = "def"))
            assertEquals(
                listOf("Hey Assistant", "OK Assistant"),
                settings.wakeWords.first().map { it.phrase }
            )
            settings.setWakeWordThreshold("w1", 99f)
            assertEquals(
                WakeWordTuning.MAX_THRESHOLD,
                settings.wakeWords.first().first { it.id == "w1" }.threshold!!,
                1e-5f
            )
            settings.setWakeWordThreshold("w1", 0f)
            assertEquals(
                WakeWordTuning.MIN_THRESHOLD,
                settings.wakeWords.first().first { it.id == "w1" }.threshold!!,
                1e-5f
            )
            settings.setWakeWordThreshold("w1", 0.15f)
            assertEquals(0.15f, settings.wakeWords.first().first { it.id == "w1" }.threshold)
            settings.saveWakeWord(
                settings.wakeWords.first().first { it.id == "w2" }.copy(threshold = 0.10f)
            )
            assertEquals(0.10f, settings.wakeWords.first().first { it.id == "w2" }.threshold)
            settings.updateWakeWordPhrase("w1", "Hey Helper")
            assertEquals("Hey Helper", settings.wakeWords.first().first { it.id == "w1" }.phrase)
            // Changing the phrase invalidates its calibrated threshold.
            assertNull(settings.wakeWords.first().first { it.id == "w1" }.threshold)
            settings.updateWakeWordPhrase("w2", "  OK Assistant  ")
            assertEquals(0.10f, settings.wakeWords.first().first { it.id == "w2" }.threshold)
            assertNull(settings.wakeWords.first().first { it.id == "w1" }.threshold)
            settings.deleteWakeWord("w1")
            assertEquals(listOf("w2"), settings.wakeWords.first().map { it.id })
            settings.clearWakeWords()
            assertTrue(settings.wakeWords.first().isEmpty())
        }
    }

    private suspend fun withSettings(
        block: suspend (SettingsRepository, DataStore<Preferences>) -> Unit
    ) {
        val file = File(context.cacheDir, "settings-test-${UUID.randomUUID()}.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val testCipher = object : SecretCipher {
                override fun encrypt(plainText: String): String =
                    java.util.Base64.getEncoder().encodeToString(plainText.toByteArray())

                override fun decrypt(encoded: String): String =
                    String(java.util.Base64.getDecoder().decode(encoded))
            }
            val settings = SettingsRepository(context, store, SecretStore(context, testCipher))
            block(settings, store)
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
