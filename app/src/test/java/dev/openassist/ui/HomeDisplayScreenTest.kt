package dev.openassist.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import dev.openassist.OpenAssistTheme
import dev.openassist.ui.home.HomeDisplayScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeDisplayScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `starts dimmed shows branding and opens settings`() {
        var opened = false
        composeRule.setContent {
            OpenAssistTheme(mode = "dark", dynamicColor = false) {
                HomeDisplayScreen(
                    lastResponse = "Hidden reply",
                    hasProfiles = true,
                    listening = false,
                    streaming = false,
                    ttsSpeaking = false,
                    partialText = "",
                    statusText = null,
                    error = null,
                    sessionNotice = null,
                    wakeEnabled = true,
                    wakePhrase = "Hey Assistant",
                    oledMode = false,
                    kioskMode = false,
                    mainViewResetNonce = 0,
                    onStopSpeaking = {},
                    onOpenSettings = { opened = true }
                )
            }
        }

        composeRule.onNodeWithText("OpenAssist").assertExists()
        composeRule.onNodeWithText("Say “Hey Assistant”").assertExists()
        composeRule.onNodeWithText("Hidden reply").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        assertTrue(opened)
    }

    @Test
    fun `tap wakes display and shows response partial and error`() {
        composeRule.setContent {
            OpenAssistTheme(mode = "dark", dynamicColor = false) {
                HomeDisplayScreen(
                    lastResponse = "Hello from the assistant",
                    hasProfiles = true,
                    listening = false,
                    streaming = false,
                    ttsSpeaking = false,
                    partialText = "",
                    statusText = null,
                    error = null,
                    sessionNotice = null,
                    wakeEnabled = true,
                    wakePhrase = "Hey Assistant",
                    oledMode = false,
                    kioskMode = false,
                    mainViewResetNonce = 0,
                    onStopSpeaking = {},
                    onOpenSettings = {}
                )
            }
        }

        composeRule.onNodeWithText("Hello from the assistant").assertDoesNotExist()
        composeRule.onRoot().performTouchInput { click(center) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Hello from the assistant").assertExists()
    }

    @Test
    fun `active display renders partial text and errors`() {
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                HomeDisplayScreen(
                    lastResponse = "Answer text",
                    hasProfiles = true,
                    listening = true,
                    streaming = false,
                    ttsSpeaking = false,
                    partialText = "partial words",
                    statusText = null,
                    error = "Something went wrong",
                    sessionNotice = null,
                    wakeEnabled = true,
                    wakePhrase = "Hey Assistant",
                    oledMode = false,
                    kioskMode = false,
                    mainViewResetNonce = 0,
                    onStopSpeaking = {},
                    onOpenSettings = {}
                )
            }
        }

        composeRule.onNodeWithText("Answer text").assertExists()
        composeRule.onNodeWithText("“partial words”").assertExists()
        composeRule.onNodeWithText("Something went wrong").assertExists()
    }

    @Test
    fun `missing profile explains setup while active`() {
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                HomeDisplayScreen(
                    lastResponse = "",
                    hasProfiles = false,
                    listening = true,
                    streaming = false,
                    ttsSpeaking = false,
                    partialText = "",
                    statusText = null,
                    error = null,
                    sessionNotice = null,
                    wakeEnabled = false,
                    wakePhrase = "Hey Assistant",
                    oledMode = false,
                    kioskMode = false,
                    mainViewResetNonce = 0,
                    onStopSpeaking = {},
                    onOpenSettings = {}
                )
            }
        }

        composeRule.onNodeWithText("Set up OpenAssist").assertExists()
        composeRule.onNodeWithText("Add a provider profile in Settings to get started.")
            .assertExists()
    }
}
