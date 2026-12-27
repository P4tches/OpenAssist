package dev.openassist.voice

import android.content.Context
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SpeakerGateTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @After
    fun tearDown() {
        SpeakerGate.clear()
    }

    @Test
    fun `no anchor accepts speech without loading the model`() {
        SpeakerGate.clear()
        assertFalse(SpeakerGate.isActive)
        assertTrue(SpeakerGate.acceptsFloats(context, floatArrayOf(1f, 2f)))
        assertTrue(SpeakerGate.acceptsPcm16(context, shortArrayOf(1, 2, 3)))
    }

    @Test
    fun `missing or too short audio fails closed when anchored`() {
        SpeakerGate.setAnchor(floatArrayOf(1f, 0f, 0f))
        assertTrue(SpeakerGate.isActive)
        assertFalse(SpeakerGate.acceptsFloats(context, null))
        assertFalse(SpeakerGate.acceptsFloats(context, FloatArray(0)))
        assertFalse(SpeakerGate.acceptsPcm16(context, ShortArray(0)))
        SpeakerGate.clear()
        assertFalse(SpeakerGate.isActive)
        assertFalse(SpeakerGate.isRequired)
        assertTrue(SpeakerGate.acceptsPcm16(context, ShortArray(0)))
    }

    @Test
    fun `required but unavailable anchor rejects speech`() {
        SpeakerGate.setAnchor(null, required = true)
        assertTrue(SpeakerGate.isRequired)
        assertFalse(SpeakerGate.isActive)
        assertFalse(SpeakerGate.acceptsFloats(context, floatArrayOf(1f)))
        assertFalse(SpeakerGate.acceptsPcm16(context, ShortArray(0)))
        SpeakerGate.clear()
    }
}
