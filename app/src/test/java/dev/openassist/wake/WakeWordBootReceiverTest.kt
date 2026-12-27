package dev.openassist.wake

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordBootReceiverTest {
    @Test
    fun `restores with any non-blank wake phrase even without legacy template`() {
        assertTrue(shouldRestoreWakeWord(true, listOf("Hey Assistant"), true))
        assertFalse(shouldRestoreWakeWord(false, listOf("Hey Assistant"), true))
        assertFalse(shouldRestoreWakeWord(true, listOf(" "), true))
        assertFalse(shouldRestoreWakeWord(true, listOf("Hey Assistant"), false))
    }
}
