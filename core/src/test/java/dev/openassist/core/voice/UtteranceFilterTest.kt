package dev.openassist.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UtteranceFilterTest {
    @Test
    fun `drops stray fragments and filler-only speech`() {
        assertFalse(UtteranceFilter.shouldAccept("the"))
        assertFalse(UtteranceFilter.shouldAccept("the on the sun", autoFollowUp = true))
        assertFalse(UtteranceFilter.shouldAccept("um", autoFollowUp = true))
        assertFalse(UtteranceFilter.shouldAccept("a an the", autoFollowUp = false))
    }

    @Test
    fun `keeps short valid answers and commands`() {
        assertTrue(UtteranceFilter.shouldAccept("yes", autoFollowUp = true))
        assertTrue(UtteranceFilter.shouldAccept("no", autoFollowUp = true))
        assertTrue(UtteranceFilter.shouldAccept("stop", autoFollowUp = true))
        assertTrue(UtteranceFilter.shouldAccept("what time is it", autoFollowUp = true))
        assertTrue(UtteranceFilter.shouldAccept("set a timer for ten seconds", autoFollowUp = true))
    }

    @Test
    fun `drops low-confidence auto follow-up speech`() {
        assertFalse(
            UtteranceFilter.shouldAccept(
                "turn on the kitchen lights",
                confidence = 0.2,
                autoFollowUp = true
            )
        )
        assertTrue(
            UtteranceFilter.shouldAccept(
                "turn on the kitchen lights",
                confidence = 0.9,
                autoFollowUp = true
            )
        )
    }
}
