package dev.openassist.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileNamingTest {
    @Test
    fun `first profile uses the plain preset name`() {
        assertEquals(
            "OpenRouter",
            uniqueProfileName("OpenRouter", emptyList())
        )
        assertEquals(
            "OpenRouter",
            uniqueProfileName("  OpenRouter  ", listOf("OpenAI"))
        )
    }

    @Test
    fun `collisions increment starting at one and skip existing suffixes`() {
        assertEquals(
            "OpenRouter-1",
            uniqueProfileName("OpenRouter", listOf("OpenRouter"))
        )
        assertEquals(
            "OpenRouter-2",
            uniqueProfileName("OpenRouter", listOf("OpenRouter", "OpenRouter-1"))
        )
        assertEquals(
            "OpenRouter-4",
            uniqueProfileName(
                "OpenRouter",
                listOf("OpenRouter", "OpenRouter-1", "OpenRouter-2", "OpenRouter-3")
            )
        )
    }

    @Test
    fun `collision detection is case insensitive and falls back when blank`() {
        assertEquals(
            "openrouter-1",
            uniqueProfileName("openrouter", listOf("OpenRouter"))
        )
        assertEquals(
            "Provider-1",
            uniqueProfileName("   ", listOf("provider"))
        )
    }

    @Test
    fun `auto fill only replaces empty or previous preset generated names`() {
        assertTrue(shouldAutoFillProfileName("", "OpenRouter"))
        assertTrue(shouldAutoFillProfileName("   ", "OpenRouter"))
        assertTrue(shouldAutoFillProfileName("OpenRouter", "OpenRouter"))
        assertTrue(shouldAutoFillProfileName("openrouter-2", "OpenRouter"))
        assertFalse(shouldAutoFillProfileName("My kitchen box", "OpenRouter"))
        assertFalse(shouldAutoFillProfileName("OpenRouter custom", "OpenRouter"))
    }

    @Test
    fun `auto name uses preset label and avoids existing names`() {
        assertEquals(
            "OpenRouter-1",
            autoProfileNameForPreset("openrouter", listOf("OpenRouter"))
        )
        assertEquals(
            "OpenRouter-2",
            autoProfileNameForPreset("openrouter", listOf("OpenRouter", "OpenRouter-1"))
        )
    }
}
