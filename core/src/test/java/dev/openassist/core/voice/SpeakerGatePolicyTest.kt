package dev.openassist.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerGatePolicyTest {
    @Test
    fun `cosine similarity handles matching opposite orthogonal and invalid vectors`() {
        assertEquals(1f, SpeakerGatePolicy.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f)), 1e-5f)
        assertEquals(-1f, SpeakerGatePolicy.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(-1f, 0f)), 1e-5f)
        assertEquals(0f, SpeakerGatePolicy.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 1e-5f)
        assertEquals(0f, SpeakerGatePolicy.cosineSimilarity(FloatArray(0), FloatArray(0)), 0f)
        assertEquals(0f, SpeakerGatePolicy.cosineSimilarity(floatArrayOf(1f), floatArrayOf(1f, 2f)), 0f)
        assertEquals(0f, SpeakerGatePolicy.cosineSimilarity(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f)), 0f)
    }

    @Test
    fun `missing or invalid inputs fail closed when an anchor is active`() {
        val anchor = floatArrayOf(1f, 0f)
        assertTrue(SpeakerGatePolicy.shouldAccept(null, anchor))
        assertFalse(SpeakerGatePolicy.shouldAccept(anchor, null))
        assertFalse(SpeakerGatePolicy.shouldAccept(FloatArray(0), anchor))
        assertFalse(SpeakerGatePolicy.shouldAccept(anchor, floatArrayOf(1f, 0f, 0f)))
    }

    @Test
    fun `similar vectors pass and dissimilar vectors are rejected`() {
        val anchor = floatArrayOf(1f, 0.1f, 0f)
        val same = floatArrayOf(0.9f, 0.2f, 0.05f)
        val different = floatArrayOf(0f, 0.1f, 1f)
        assertTrue(SpeakerGatePolicy.shouldAccept(anchor, same))
        assertFalse(SpeakerGatePolicy.shouldAccept(anchor, different))
        assertTrue(SpeakerGatePolicy.shouldAccept(anchor, different, threshold = -1f))
    }
}
