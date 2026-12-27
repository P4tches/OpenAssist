package dev.openassist.core.wake

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeSpeechGateTest {
    private fun chunk(value: Short, size: Int = 1600) = ShortArray(size) { value }

    @Test
    fun `quiet audio stays withheld`() {
        val gate = WakeSpeechGate()
        var now = 0L
        repeat(10) {
            assertEquals(WakeSpeechGate.Action.SILENCE, gate.onChunk(chunk(20), 1600, now))
            now += 100
        }
    }

    @Test
    fun `speech starts and continues through hangover before ending`() {
        val gate = WakeSpeechGate()
        assertEquals(WakeSpeechGate.Action.SILENCE, gate.onChunk(chunk(20), 1600, 0))
        assertEquals(WakeSpeechGate.Action.SPEECH_START, gate.onChunk(chunk(2000), 1600, 100))
        // Short silence inside the phrase stays in SPEECH during hangover.
        assertEquals(WakeSpeechGate.Action.SPEECH, gate.onChunk(chunk(20), 1600, 200))
        assertEquals(WakeSpeechGate.Action.SPEECH, gate.onChunk(chunk(20), 1600, 700))
        // Past the 600 ms hangover the stream resets.
        assertEquals(WakeSpeechGate.Action.SPEECH_END, gate.onChunk(chunk(20), 1600, 800))
        assertEquals(WakeSpeechGate.Action.SILENCE, gate.onChunk(chunk(20), 1600, 900))
    }

    @Test
    fun `speech resuming during hangover does not retrigger start`() {
        val gate = WakeSpeechGate()
        assertEquals(WakeSpeechGate.Action.SPEECH_START, gate.onChunk(chunk(2000), 1600, 0))
        assertEquals(WakeSpeechGate.Action.SPEECH, gate.onChunk(chunk(20), 1600, 100))
        assertEquals(WakeSpeechGate.Action.SPEECH, gate.onChunk(chunk(2000), 1600, 400))
        assertEquals(WakeSpeechGate.Action.SPEECH, gate.onChunk(chunk(20), 1600, 900))
        assertEquals(WakeSpeechGate.Action.SPEECH, gate.onChunk(chunk(20), 1600, 1000))
        assertEquals(WakeSpeechGate.Action.SPEECH_END, gate.onChunk(chunk(20), 1600, 1100))
    }

    @Test
    fun `last chunk speech reports the current chunk rather than hangover`() {
        val gate = WakeSpeechGate()
        gate.onChunk(chunk(2000), 1600, 0)
        assertEquals(true, gate.lastChunkSpeech)
        gate.onChunk(chunk(20), 1600, 100)
        assertEquals(false, gate.lastChunkSpeech)
    }

    @Test
    fun `reset clears active speech state`() {
        val gate = WakeSpeechGate()
        assertEquals(WakeSpeechGate.Action.SPEECH_START, gate.onChunk(chunk(2000), 1600, 0))
        gate.reset()
        assertEquals(WakeSpeechGate.Action.SILENCE, gate.onChunk(chunk(20), 1600, 100))
        assertEquals(WakeSpeechGate.Action.SPEECH_START, gate.onChunk(chunk(2000), 1600, 200))
    }
}
