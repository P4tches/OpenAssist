package dev.openassist.ui

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.openassist.OpenAssistTheme
import dev.openassist.core.data.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InterfaceCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `switching to home display requires confirmation`() {
        var selectedMode: String? = null
        val oled = mutableListOf<Boolean>()
        val kiosk = mutableListOf<Boolean>()
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                InterfaceCard(
                    setupMode = SettingsRepository.SETUP_MODE_PHONE,
                    homeDisplayOled = false,
                    homeDisplayKiosk = false,
                    onSelectMode = { selectedMode = it },
                    onSetHomeDisplayOled = { oled += it },
                    onSetHomeDisplayKiosk = { kiosk += it }
                )
            }
        }

        composeRule.onNodeWithText("Home Display options").assertDoesNotExist()
        composeRule.onNodeWithText("Home Display").performClick()
        composeRule.onNodeWithText("Switch to Home Display?").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        assertNull(selectedMode)
        composeRule.onNodeWithText("Switch to Home Display?").assertDoesNotExist()

        composeRule.onNodeWithText("Home Display").performClick()
        composeRule.onNodeWithText("Restart").performClick()
        assertEquals(SettingsRepository.SETUP_MODE_HOME, selectedMode)
        assertEquals(emptyList<Boolean>(), oled)
        assertEquals(emptyList<Boolean>(), kiosk)
    }

    @Test
    fun `home display options toggle and reset`() {
        val oled = mutableListOf<Boolean>()
        val kiosk = mutableListOf<Boolean>()
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                InterfaceCard(
                    setupMode = SettingsRepository.SETUP_MODE_HOME,
                    homeDisplayOled = false,
                    homeDisplayKiosk = false,
                    onSelectMode = {},
                    onSetHomeDisplayOled = { oled += it },
                    onSetHomeDisplayKiosk = { kiosk += it }
                )
            }
        }

        composeRule.onNodeWithText("Home Display options").assertExists()
        val toggleables = composeRule.onAllNodes(isToggleable())
        toggleables[2].performClick()
        toggleables[3].performClick()
        assertEquals(listOf(true), oled)
        assertEquals(listOf(true), kiosk)

        composeRule.onNodeWithContentDescription("Reset OLED optimized to default").performClick()
        composeRule.onNodeWithText("Reset").performClick()
        composeRule.onNodeWithContentDescription("Reset Kiosk mode to default").performClick()
        composeRule.onNodeWithText("Reset").performClick()
        assertEquals(listOf(true, false), oled)
        assertEquals(listOf(true, false), kiosk)
    }
}
