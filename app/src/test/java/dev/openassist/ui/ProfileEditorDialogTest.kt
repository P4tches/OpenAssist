package dev.openassist.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.openassist.OpenAssistTheme
import dev.openassist.core.data.OpenAssistRepository
import dev.openassist.core.model.ProviderConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileEditorDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `validates url and insecure http before saving`() {
        val saved = mutableListOf<Pair<ProviderConfig, String>>()
        val repo = OpenAssistRepository(RuntimeEnvironment.getApplication())
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                ProfileEditorDialog(
                    profile = ProviderConfig(id = "new", name = "", baseUrl = "", model = ""),
                    existingKey = "",
                    existingProfileNames = emptyList(),
                    repo = repo,
                    onDismiss = {},
                    onSave = { profile, key -> saved += profile to key }
                )
            }
        }

        clickSave()
        composeRule.onNodeWithText("Base URL must start with http:// or https://").assertExists()

        field(1).performScrollTo().performTextReplacement("http://localhost:8080/v1")
        clickSave()
        composeRule.onNodeWithText("Plain HTTP requires \"Allow insecure connections\" to be enabled")
            .assertExists()

        composeRule.onAllNodes(isToggleable())[1].performScrollTo().performClick()
        composeRule.onNodeWithText(
            "Warning: traffic and certificates will not be verified. Only use on trusted networks."
        ).assertExists()

        field(2).performScrollTo().performTextReplacement("secret-key")
        field(3).performScrollTo().performTextReplacement("my-model")
        clickSave()

        assertEquals(1, saved.size)
        val (profile, key) = saved.single()
        assertEquals("http://localhost:8080/v1", profile.baseUrl)
        assertEquals("my-model", profile.model)
        assertEquals("secret-key", key)
        assertTrue(profile.allowInsecureTls)
        assertEquals("Provider", profile.name)
    }

    @Test
    fun `normalizes profile fields headers and clamps numeric settings`() {
        val saved = mutableListOf<Pair<ProviderConfig, String>>()
        val repo = OpenAssistRepository(RuntimeEnvironment.getApplication())
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                ProfileEditorDialog(
                    profile = ProviderConfig(
                        id = "edit",
                        name = "Old",
                        baseUrl = "https://old.example/v1",
                        model = "old"
                    ),
                    existingKey = "",
                    existingProfileNames = emptyList(),
                    repo = repo,
                    onDismiss = {},
                    onSave = { profile, key -> saved += profile to key }
                )
            }
        }

        field(0).performScrollTo().performTextReplacement("  My Box  ")
        field(1).performScrollTo().performTextReplacement(" https://example.com/v1 ")
        field(2).performScrollTo().performTextReplacement("key-1")
        field(3).performScrollTo().performTextReplacement(" model-x ")
        field(4).performScrollTo().performTextReplacement("Custom prompt")
        field(5).performScrollTo().performTextReplacement("9.5")
        field(6).performScrollTo().performTextReplacement("0")
        field(7).performScrollTo().performTextReplacement("   ")
        field(8).performScrollTo().performTextReplacement(
            "\nX-One: value\nBadLine\n : ignored\nX-Two:  two  "
        )
        clickSave()

        assertEquals(1, saved.size)
        val (profile, key) = saved.single()
        assertEquals("edit", profile.id)
        assertEquals("My Box", profile.name)
        assertEquals("https://example.com/v1", profile.baseUrl)
        assertEquals("model-x", profile.model)
        assertEquals("key-1", key)
        assertEquals("Custom prompt", profile.systemPrompt)
        assertTrue(profile.systemPromptCustom)
        assertEquals(2.0, profile.temperature, 0.0)
        assertEquals(1, profile.maxTokens)
        assertEquals("{}", profile.extraBody)
        assertEquals(mapOf("X-One" to "value", "X-Two" to "two"), profile.headers)
    }

    @Test
    fun `selecting a preset applies defaults and saves preset id`() {
        val saved = mutableListOf<ProviderConfig>()
        val repo = OpenAssistRepository(RuntimeEnvironment.getApplication())
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                ProfileEditorDialog(
                    profile = ProviderConfig(id = "preset", name = "", baseUrl = "https://", model = ""),
                    existingKey = "",
                    existingProfileNames = emptyList(),
                    repo = repo,
                    onDismiss = {},
                    onSave = { profile, _ -> saved += profile }
                )
            }
        }

        composeRule.onNodeWithText("Preset: Custom").performClick()
        composeRule.onNodeWithText("DeepSeek").performClick()
        composeRule.onNodeWithText("Preset: DeepSeek").assertExists()
        composeRule.onNodeWithText(
            "OpenAI-compatible endpoint; /v1 is appended automatically. Supports deepseek-chat and deepseek-reasoner."
        ).assertExists()
        clickSave()

        assertEquals(1, saved.size)
        val profile = saved.single()
        assertEquals("deepseek", profile.presetId)
        assertEquals("https://api.deepseek.com", profile.baseUrl)
        assertEquals("deepseek-chat", profile.model)
        assertFalse(profile.allowInsecureTls)
    }

    private fun field(index: Int) = composeRule.onAllNodes(hasSetTextAction())[index]

    private fun clickSave() {
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
    }
}
