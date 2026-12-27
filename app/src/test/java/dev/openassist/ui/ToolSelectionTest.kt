package dev.openassist.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolSelectionTest {
    @Test
    fun `setEnabled toggles one tool without touching others`() {
        val initial = setOf("alpha", "beta")
        assertEquals(setOf("alpha"), ToolSelection.setEnabled(initial, "beta", true))
        assertEquals(setOf("alpha", "beta", "gamma"), ToolSelection.setEnabled(initial, "gamma", false))
    }

    @Test
    fun `select all and clear all produce expected sets`() {
        val tools = setOf("alpha", "beta")
        assertEquals(emptySet<String>(), ToolSelection.allEnabled())
        assertEquals(tools, ToolSelection.allDisabled(tools))
    }

    @Test
    fun `save filters stale tool names not returned by server`() {
        val tools = setOf("alpha", "beta")
        val disabled = setOf("beta", "removed_tool")
        assertEquals(setOf("beta"), ToolSelection.filteredForSave(disabled, tools))
    }
}
