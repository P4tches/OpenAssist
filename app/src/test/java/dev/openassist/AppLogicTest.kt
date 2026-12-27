package dev.openassist

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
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

    @Test
    fun `internal launch token protects wake and navigation extras`() {
        val context: Application = RuntimeEnvironment.getApplication()
        val internal = AssistActivity.internalWakeIntent(context)
        assertTrue(InternalLaunchGuard.isInternal(context, internal))
        assertEquals(AssistActivity.ACTION_WAKE_WORD, internal.action)

        val forged = Intent(context, AssistActivity::class.java)
            .setAction(AssistActivity.ACTION_WAKE_WORD)
            .putExtra(AssistActivity.EXTRA_THREAD_ID, "thread-1")
        assertFalse(InternalLaunchGuard.isInternal(context, forged))
    }
}
