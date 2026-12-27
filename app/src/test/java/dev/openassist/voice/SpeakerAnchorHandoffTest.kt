package dev.openassist.voice

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeakerAnchorHandoffTest {
    @After
    fun tearDown() {
        SpeakerAnchorHandoff.clear()
    }

    @Test
    fun `anchor is one shot`() {
        SpeakerAnchorHandoff.set(shortArrayOf(1, 2, 3))
        assertArrayEquals(shortArrayOf(1, 2, 3), SpeakerAnchorHandoff.claim())
        assertNull(SpeakerAnchorHandoff.claim())
    }

    @Test
    fun `new anchor overwrites previous and clear removes it`() {
        SpeakerAnchorHandoff.set(shortArrayOf(1, 2))
        SpeakerAnchorHandoff.set(shortArrayOf(3, 4))
        assertArrayEquals(shortArrayOf(3, 4), SpeakerAnchorHandoff.claim())

        SpeakerAnchorHandoff.set(shortArrayOf(5, 6))
        SpeakerAnchorHandoff.clear()
        assertNull(SpeakerAnchorHandoff.claim())
    }

    @Test
    fun `stale anchor expires`() {
        SpeakerAnchorHandoff.set(shortArrayOf(7, 8))
        val staleAt = System.nanoTime() + 16_000_000_000L
        assertNull(SpeakerAnchorHandoff.claimAt(staleAt))
        assertNull(SpeakerAnchorHandoff.claim())
    }
}
