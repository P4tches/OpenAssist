package dev.openassist.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.isToggleable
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
class AppearanceCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `selects theme modes toggles dynamic color and resets it`() {
        val selected = mutableListOf<String>()
        val dynamicValues = mutableListOf<Boolean>()
        val themeMode = mutableStateOf("light")
        val dynamicColor = mutableStateOf(true)
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                AppearanceCard(
                    themeMode = themeMode.value,
                    dynamicColor = dynamicColor.value,
                    onSelect = {
                        selected += it
                        themeMode.value = it
                    },
                    onDynamicColorChange = {
                        dynamicValues += it
                        dynamicColor.value = it
                    }
                )
            }
        }

        composeRule.onNodeWithText("Dark").performClick()
        composeRule.onNodeWithText("Auto").performClick()
        composeRule.onNodeWithText("Light").performClick()
        assertEquals(listOf("dark", "auto", "light"), selected)

        val toggleables = composeRule.onAllNodes(isToggleable())
        toggleables[3].performClick()
        assertEquals(listOf(false), dynamicValues)

        composeRule.onNodeWithContentDescription("Reset Dynamic color to default").performClick()
        composeRule.onNodeWithText("Reset").performClick()
        assertEquals(listOf(false, true), dynamicValues)
    }
}
