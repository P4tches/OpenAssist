package dev.openassist.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BargeInPolicyTest {
    @Test
    fun `ignores short backchannels`() {
        assertTrue(BargeInPolicy.isBackchannel("mm-hmm"))
        assertTrue(BargeInPolicy.isBackchannel("Okay!"))
        assertTrue(BargeInPolicy.isBackchannel("yeah"))
        assertTrue(BargeInPolicy.isBackchannel("got it"))
        assertFalse(BargeInPolicy.isBackchannel("no, use five"))
        assertFalse(BargeInPolicy.isBackchannel("wait"))
    }

    @Test
    fun `drops echo of the assistant's own speech`() {
        val spoken = "The weather in Paris is sunny and warm today"
        assertTrue(BargeInPolicy.isEcho("weather in paris", spoken))
        assertTrue(BargeInPolicy.isEcho("sunny and warm", spoken))
        assertFalse(BargeInPolicy.isEcho("what about tomorrow", spoken))
        assertTrue(
            BargeInPolicy.isEcho(
                "I'm ready",
                "Yep, I'm right here on your phone. Want me to check something on it, like your volume or location?"
            )
        )
        assertTrue(
            BargeInPolicy.isEcho(
                "same thing a twelve ounce cans of cherry coke has one hundred and fifty calories cherry coke zero has none",
                "Same thing: a 12-ounce can of Cherry Coke has 150 calories. Cherry Coke Zero has none."
            )
        )
    }

    @Test
    fun `barge in requires novel speech and can be disabled`() {
        val spoken = "The weather in Paris is sunny"
        assertTrue(BargeInPolicy.shouldBargeIn("wait, use London", spoken))
        assertTrue(BargeInPolicy.shouldBargeIn("no", spoken))
        assertFalse(BargeInPolicy.shouldBargeIn("mm-hmm", spoken))
        assertFalse(BargeInPolicy.shouldBargeIn("weather in paris", spoken))
        assertFalse(
            BargeInPolicy.shouldBargeIn(
                "No worries.",
                "No worries. The number you're thinking of is 150 million kilometers."
            )
        )
        assertFalse(BargeInPolicy.shouldBargeIn("wait", spoken, bargeInEnabled = false))
    }

    @Test
    fun `strips wake phrase prefix and keeps the query`() {
        val phrases = listOf("Hey Assistant")
        assertEquals("what's the weather", BargeInPolicy.stripWakePhrase("Hey Assistant, what's the weather", phrases))
        assertEquals("stop", BargeInPolicy.stripWakePhrase("hey assistant stop", phrases))
        assertEquals("", BargeInPolicy.stripWakePhrase("Hey Assistant", phrases))
        assertEquals("tell me a joke", BargeInPolicy.stripWakePhrase("tell me a joke", phrases))
        assertEquals("what time is it", BargeInPolicy.stripWakePhrase("um, hey assistant, what time is it", phrases))
        assertEquals("", BargeInPolicy.stripWakePhrase("Hey Assistant. Hey Assistant. Hey Assistant.", phrases))
        assertEquals("what time is it?", BargeInPolicy.stripWakePhrase("Hey Assistant, what time is it? Hey Assistant", phrases))
    }

    @Test
    fun `dismiss commands cover stop and conversation endings`() {
        assertTrue(BargeInPolicy.isDismissCommand("stop"))
        assertTrue(BargeInPolicy.isDismissCommand("never mind"))
        assertTrue(BargeInPolicy.isDismissCommand("bye"))
        assertFalse(BargeInPolicy.isDismissCommand("stopwatch"))
    }
}
