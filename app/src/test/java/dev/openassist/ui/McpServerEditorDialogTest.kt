package dev.openassist.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.openassist.McpServerEditorDialog
import dev.openassist.OpenAssistTheme
import dev.openassist.core.model.McpServerConfig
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
class McpServerEditorDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `validates url allows insecure http parses headers and trims fields`() {
        val saved = mutableListOf<Pair<McpServerConfig, String>>()
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                McpServerEditorDialog(
                    server = McpServerConfig(id = "new", name = "", url = "", enabled = true),
                    isNew = true,
                    existingClientSecret = "",
                    onDismiss = {},
                    onSave = { server, secret -> saved += server to secret }
                )
            }
        }

        composeRule.onNodeWithText("Add MCP server").assertExists()
        clickSave()
        composeRule.onNodeWithText("Server URL must start with http:// or https://").assertExists()

        field(1).performScrollTo().performTextReplacement("http://localhost:5678/mcp")
        clickSave()
        composeRule.onNodeWithText("Plain HTTP requires \"Allow insecure connections\" to be enabled")
            .assertExists()

        composeRule.onAllNodes(isToggleable())[0].performScrollTo().performClick()
        composeRule.onNodeWithText(
            "Warning: traffic and certificates will not be verified. Only use on trusted networks."
        ).assertExists()

        field(0).performScrollTo().performTextReplacement("  Home  ")
        field(2).performScrollTo().performTextReplacement(
            "Authorization: Bearer secret\nInvalidLine\nX-Test: value"
        )
        field(3).performScrollTo().performTextReplacement(" cid ")
        field(4).performScrollTo().performTextReplacement("csecret")
        field(5).performScrollTo().performTextReplacement(" read write ")
        field(6).performScrollTo().performTextReplacement(" https://auth.example ")
        composeRule.onAllNodes(isToggleable())[1].performScrollTo().performClick()
        clickSave()

        assertEquals(1, saved.size)
        val (server, secret) = saved.single()
        assertEquals("new", server.id)
        assertEquals("Home", server.name)
        assertEquals("http://localhost:5678/mcp", server.url)
        assertEquals(
            mapOf("Authorization" to "Bearer secret", "X-Test" to "value"),
            server.headers
        )
        assertEquals("cid", server.clientId)
        assertEquals("read write", server.oauthScopes)
        assertEquals("https://auth.example", server.authorizationServer)
        assertEquals("csecret", secret)
        assertTrue(server.allowInsecureTls)
        assertFalse(server.enabled)
    }

    @Test
    fun `existing server is prefilled and cancel does not save`() {
        var saved: Pair<McpServerConfig, String>? = null
        var dismissed = false
        composeRule.setContent {
            OpenAssistTheme(mode = "light", dynamicColor = false) {
                McpServerEditorDialog(
                    server = McpServerConfig(
                        id = "server-1",
                        name = "Existing",
                        url = "https://example.com/mcp",
                        enabled = true
                    ),
                    isNew = false,
                    existingClientSecret = "existing-secret",
                    onDismiss = { dismissed = true },
                    onSave = { server, secret -> saved = server to secret }
                )
            }
        }

        composeRule.onNodeWithText("Edit MCP server").assertExists()
        composeRule.onNodeWithText("Existing").assertExists()
        composeRule.onNodeWithText("Cancel").performScrollTo().performClick()
        assertTrue(dismissed)
        assertNull(saved)
    }

    private fun field(index: Int) = composeRule.onAllNodes(hasSetTextAction())[index]

    private fun clickSave() {
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
    }
}
