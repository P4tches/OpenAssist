package dev.openassist.voice

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeAudioHandoffTest {
    @After
    fun tearDown() {
        WakeAudioHandoff.clear()
    }

    @Test
    fun `pre-roll plus post-wake audio are handed to the transcriber`() {
        WakeAudioHandoff.begin(listOf(shortArrayOf(1, 2, 3)))
        WakeAudioHandoff.append(shortArrayOf(4, 5), 2)
        assertTrue(WakeAudioHandoff.claim())
        assertTrue(WakeAudioHandoff.isClaimed())
        WakeAudioHandoff.append(shortArrayOf(6, 7), 2)
        WakeAudioHandoff.producerFinished()
        WakeAudioHandoff.awaitProducerFinished(100)
        assertArrayEquals(shortArrayOf(1, 2, 3, 4, 5, 6, 7), WakeAudioHandoff.drain())
        assertFalse(WakeAudioHandoff.claim())
    }

    @Test
    fun `claim returns false without pending wake audio`() {
        WakeAudioHandoff.clear()
        assertFalse(WakeAudioHandoff.claim())
    }
}
