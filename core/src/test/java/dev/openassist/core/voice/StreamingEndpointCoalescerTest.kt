package dev.openassist.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingEndpointCoalescerTest {
    @Test
    fun `waits for the endpoint hold window before emitting a result`() {
        val events = mutableListOf<TranscriptEvent>()
        val coalescer = StreamingEndpointCoalescer(holdMs = 900L)

        coalescer.onLineText("hello world") { events += it }
        assertEquals(listOf(TranscriptEvent.Partial("hello world")), events)

        coalescer.onLineCompleted("hello world", null, nowMs = 1_000L) { events += it }
        assertTrue(events.none { it is TranscriptEvent.Result })

        coalescer.checkReady(1_899L) { events += it }
        assertTrue(events.none { it is TranscriptEvent.Result })

        coalescer.checkReady(1_900L) { events += it }
        assertEquals(TranscriptEvent.Result("hello world", confidence = null), events.last())

        val count = events.size
        coalescer.checkReady(3_000L) { events += it }
        assertEquals(count, events.size)
    }

    @Test
    fun `merges lines that finish inside the same hold window`() {
        val events = mutableListOf<TranscriptEvent>()
        val coalescer = StreamingEndpointCoalescer(holdMs = 900L)

        coalescer.onLineCompleted("set a timer", null, nowMs = 0L) { events += it }
        coalescer.onLineText("for five") { events += it }
        assertEquals(TranscriptEvent.Partial("set a timer for five"), events.last())

        coalescer.onLineCompleted("for five minutes", null, nowMs = 400L) { events += it }
        coalescer.checkReady(1_299L) { events += it }
        assertTrue(events.none { it is TranscriptEvent.Result })

        coalescer.checkReady(1_300L) { events += it }
        assertEquals(TranscriptEvent.Result("set a timer for five minutes", confidence = null), events.last())
    }

    @Test
    fun `speaker rejection clears partial and does not schedule a result`() {
        val events = mutableListOf<TranscriptEvent>()
        val coalescer = StreamingEndpointCoalescer(holdMs = 900L) { false }

        coalescer.onLineText("tv dialogue") { events += it }
        assertEquals(TranscriptEvent.Partial("tv dialogue"), events.last())

        coalescer.onLineCompleted("tv dialogue", floatArrayOf(0.1f), nowMs = 0L) { events += it }
        assertEquals(TranscriptEvent.Partial(""), events.last())

        coalescer.checkReady(5_000L) { events += it }
        assertTrue(events.none { it is TranscriptEvent.Result })
    }

    @Test
    fun `continued speech cancels pending result until the new line completes`() {
        val events = mutableListOf<TranscriptEvent>()
        val coalescer = StreamingEndpointCoalescer(holdMs = 900L)

        coalescer.onLineCompleted("first part", null, nowMs = 0L) { events += it }
        coalescer.checkReady(1_000L) { events += it }
        assertEquals(TranscriptEvent.Result("first part", confidence = null), events.last())
        events.clear()

        coalescer.onLineCompleted("second part", null, nowMs = 2_000L) { events += it }
        coalescer.onLineText("continuing") { events += it }
        coalescer.checkReady(5_000L) { events += it }
        assertFalse(events.any { it is TranscriptEvent.Result })

        coalescer.onLineCompleted("continuing now", null, nowMs = 5_100L) { events += it }
        coalescer.checkReady(6_000L) { events += it }
        assertEquals(
            TranscriptEvent.Result("second part continuing now", confidence = null),
            events.last()
        )
    }

    @Test
    fun `reset discards pending and partial state`() {
        val events = mutableListOf<TranscriptEvent>()
        val coalescer = StreamingEndpointCoalescer(holdMs = 900L)
        coalescer.onLineText("hello") { events += it }
        coalescer.onLineCompleted("hello", null, nowMs = 0L) { events += it }
        coalescer.reset()
        coalescer.checkReady(5_000L) { events += it }
        assertTrue(events.none { it is TranscriptEvent.Result })
    }
}
