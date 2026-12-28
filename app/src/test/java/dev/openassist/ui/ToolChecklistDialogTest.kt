package dev.openassist.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.openassist.OpenAssistTheme
import dev.openassist.core.mcp.McpTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolChecklistDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val tools = listOf(
        McpTool("alpha", "Alpha description", "{}", title = "Alpha title"),
        McpTool("beta", "Beta description", "{}")
    )

    @Test
    fun `toggles tools and filters stale disabled names on save`() {
        val saves = mutableListOf<Set<String>>()
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                ToolChecklistDialog(
                    title = "Test tools",
                    tools = tools,
                    existingDisabled = setOf("beta", "removed_tool"),
                    onDismiss = {},
                    onSave = { saves += it }
                )
            }
        }

        composeRule.onNodeWithText("Test tools").assertExists()
        composeRule.onNodeWithText("Alpha title — Alpha description").assertExists()
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(setOf("beta"), saves.last())

        composeRule.onNodeWithText("Clear all").performClick()
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(setOf("alpha", "beta"), saves.last())

        composeRule.onNodeWithText("Select all").performClick()
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(setOf("alpha"), saves.last())
    }

    @Test
    fun `loading state disables save and shows progress`() {
        var dismissed = false
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                ToolChecklistDialog(
                    title = "Loading tools",
                    tools = emptyList(),
                    existingDisabled = emptySet(),
                    loading = true,
                    onDismiss = { dismissed = true },
                    onSave = {}
                )
            }
        }

        composeRule.onNodeWithText("Loading tools…").assertExists()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        composeRule.onNodeWithText("Cancel").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun `error state shows message retry and disables save`() {
        var retried = 0
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                ToolChecklistDialog(
                    title = "Failed tools",
                    tools = emptyList(),
                    existingDisabled = emptySet(),
                    error = "Could not fetch tools",
                    onRetry = { retried++ },
                    onDismiss = {},
                    onSave = {}
                )
            }
        }

        composeRule.onNodeWithText("Could not fetch tools").assertExists()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        composeRule.onNodeWithText("Retry").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun `empty tool list reports no tools`() {
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                ToolChecklistDialog(
                    title = "Empty",
                    tools = emptyList(),
                    existingDisabled = emptySet(),
                    onDismiss = {},
                    onSave = {}
                )
            }
        }

        composeRule.onNodeWithText("This server advertises no tools.").assertExists()
    }
}
