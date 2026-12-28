package dev.openassist.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.openassist.OpenAssistTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResetSettingButtonTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `cancel keeps value and confirm invokes reset`() {
        var resets = 0
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                ResetSettingButton("Theme", "Dark") { resets++ }
            }
        }

        composeRule.onNodeWithContentDescription("Reset Theme to default").performClick()
        composeRule.onNodeWithText("Reset Theme?").assertExists()
        composeRule.onNodeWithText("This will restore the default: Dark.").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(0, resets)
        composeRule.onNodeWithText("Reset Theme?").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Reset Theme to default").performClick()
        composeRule.onNodeWithText("Reset").performClick()
        assertEquals(1, resets)
        composeRule.onNodeWithText("Reset Theme?").assertDoesNotExist()
    }
}
