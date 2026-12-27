package dev.openassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppLogicTest {
    @Test
    fun `launch destination waits then routes to onboarding or assistant`() {
        assertNull(launchDestination(null))
        assertEquals(LaunchDestination.ONBOARDING, launchDestination(false))
        assertEquals(LaunchDestination.ASSISTANT, launchDestination(true))
    }

    @Test
    fun `dark theme resolution respects explicit mode and auto fallback`() {
        assertEquals(true, resolveDarkTheme("dark", systemInDarkTheme = false))
        assertEquals(false, resolveDarkTheme("light", systemInDarkTheme = true))
        assertEquals(true, resolveDarkTheme("auto", systemInDarkTheme = true))
        assertEquals(false, resolveDarkTheme("auto", systemInDarkTheme = false))
        assertEquals(false, resolveDarkTheme("unknown", systemInDarkTheme = false))
        assertEquals(true, resolveDarkTheme("unknown", systemInDarkTheme = true))
    }
}
