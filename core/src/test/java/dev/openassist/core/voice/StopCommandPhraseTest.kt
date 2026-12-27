package dev.openassist.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopCommandPhraseTest {
    @Test
    fun `matches short stop commands`() {
        assertTrue(StopCommandPhrase.matches("stop"))
        assertTrue(StopCommandPhrase.matches("Stop!"))
        assertTrue(StopCommandPhrase.matches("stop it"))
        assertTrue(StopCommandPhrase.matches("cancel the timer"))
        assertTrue(StopCommandPhrase.matches("dismiss alarm"))
        assertTrue(StopCommandPhrase.matches("be quiet"))
    }

    @Test
    fun `matches configured wake phrase with punctuation and trailing words`() {
        assertTrue(WakePhraseMatcher.matches("Hey Assistant", "Hey Assistant"))
        assertTrue(WakePhraseMatcher.matches("hey assistant, what's the weather", "Hey Assistant"))
        assertTrue(WakePhraseMatcher.matches("  Hey   Assistant!  ", "Hey Assistant"))
        assertFalse(WakePhraseMatcher.matches("hey", "Hey Assistant"))
        assertFalse(WakePhraseMatcher.matches("Hey Assistantish", "Hey Assistant"))
        assertFalse(WakePhraseMatcher.matches("", "Hey Assistant"))
    }

    @Test
    fun `does not match normal assistant speech`() {
        assertFalse(StopCommandPhrase.matches(""))
        assertFalse(StopCommandPhrase.matches("The stop button is on the left"))
        assertFalse(StopCommandPhrase.matches("Please explain how cancellation works in detail"))
        assertFalse(StopCommandPhrase.matches("stopping the process requires root"))
    }
}
