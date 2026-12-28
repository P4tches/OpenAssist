package dev.openassist.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.openassist.OpenAssistApp
import dev.openassist.OpenAssistTheme
import dev.openassist.core.model.ProviderConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
class OnboardingScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `requires mode selection then advances to permissions and back`() {
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                OnboardingScreen(onFinish = {})
            }
        }

        composeRule.onNodeWithText("How will you use OpenAssist?").assertExists()
        composeRule.onNodeWithText("Choose how you'll use OpenAssist to continue.").assertExists()
        composeRule.onNodeWithText("Continue").assertIsNotEnabled()

        composeRule.onNodeWithText("Gemini App Replacement").performScrollTo().performClick()
        composeRule.onNodeWithText("Continue").assertIsEnabled()
        composeRule.onNodeWithText("Continue").performClick()

        composeRule.onNodeWithText("Enable permissions").assertExists()
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithText("How will you use OpenAssist?").assertExists()
    }

    @Test
    fun `walks through setup and persists completion on finish`() {
        val app = RuntimeEnvironment.getApplication() as OpenAssistApp
        runBlocking {
            app.repo.settings.saveProfile(
                ProviderConfig(
                    id = "onboarding-test",
                    name = "Test Profile",
                    baseUrl = "https://example.com/v1",
                    model = "test-model"
                ),
                ""
            )
        }
        var finished = false
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                OnboardingScreen(onFinish = { finished = true })
            }
        }

        composeRule.onNodeWithText("Gemini App Replacement").performScrollTo().performClick()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.onNodeWithText("Enable permissions").assertExists()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.onNodeWithText("Connect your first LLM").assertExists()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.onNodeWithText("Set up your wake phrases").assertExists()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.onNodeWithText("Voice and speech models").assertExists()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.onNodeWithText("You're all set").assertExists()
        composeRule.onNodeWithText("Start using OpenAssist").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { finished }
        runBlocking {
            assertTrue(app.repo.settings.onboardingCompleted.first())
            assertTrue(app.repo.settings.wakeWordEnabled.first())
            assertFalse(app.repo.settings.wakeWords.first().isEmpty())
            app.repo.settings.profiles.first().forEach { app.repo.settings.deleteProfile(it.id) }
            app.repo.settings.setOnboardingCompleted(false)
            app.repo.settings.setWakeWordEnabled(false)
            app.repo.settings.setSetupMode("")
            app.repo.settings.resetWakeWords()
        }
    }
}
