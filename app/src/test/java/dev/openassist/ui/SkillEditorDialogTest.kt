package dev.openassist.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dev.openassist.OpenAssistTheme
import dev.openassist.core.model.SkillConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkillEditorDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `validates required fields and trims saved skill values`() {
        var saved: SkillConfig? = null
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                SkillEditorDialog(
                    skill = SkillConfig(id = "skill-1"),
                    onDismiss = {},
                    onSave = { saved = it }
                )
            }
        }

        composeRule.onNodeWithText("Add skill").assertIsDisplayed()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        composeRule.onNodeWithText("Skill name is required").assertExists()

        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("  Pirate  ")
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        composeRule.onNodeWithText("Instructions are required").assertExists()

        fields[1].performTextInput("  Use for pirate requests  ")
        fields[2].performTextInput("  Speak like a pirate.  ")
        composeRule.onAllNodes(isToggleable())[0].performScrollTo().performClick()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()

        val result = saved
        assertTrue(result != null)
        assertEquals("skill-1", result!!.id)
        assertEquals("Pirate", result.name)
        assertEquals("Use for pirate requests", result.description)
        assertEquals("Speak like a pirate.", result.instructions)
        assertFalse(result.enabled)
    }

    @Test
    fun `existing skill is prefilled and cancel does not save`() {
        var saved: SkillConfig? = null
        var dismissed = false
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                SkillEditorDialog(
                    skill = SkillConfig(
                        id = "skill-2",
                        name = "Recipe",
                        description = "Cooking",
                        instructions = "Give a recipe.",
                        enabled = true
                    ),
                    onDismiss = { dismissed = true },
                    onSave = { saved = it }
                )
            }
        }

        composeRule.onNodeWithText("Edit skill").assertIsDisplayed()
        composeRule.onNodeWithText("Recipe").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()

        assertTrue(dismissed)
        assertNull(saved)
    }
}
