package dev.openassist.core.voice

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StopCommandListenerTest {
    private class FakeTranscriber : StreamingTranscriber {
        val events = MutableSharedFlow<TranscriptEvent>(extraBufferCapacity = 16)
        var cancelled = false
        override fun start(): Flow<TranscriptEvent> = events
        override fun stop() = Unit
        override fun cancel() {
            cancelled = true
        }
    }

    private fun TestScope.listener(
        transcriber: FakeTranscriber,
        stops: MutableList<String>,
        wakes: MutableList<String> = mutableListOf(),
        wakePhrases: List<String> = emptyList()
    ): StopCommandListener = StopCommandListener(
        createTranscriber = { transcriber },
        wakePhrasesProvider = { wakePhrases },
        onWake = { wakes += "wake" },
        onStop = { stops += "stop" },
        scope = backgroundScope,
        restartDelayMs = 10L
    )

    @Test
    fun `stop phrase triggers once and stops capture`() = runTest {
        val transcriber = FakeTranscriber()
        val stops = mutableListOf<String>()
        val listener = listener(transcriber, stops)
        listener.start()
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("please"))
        runCurrent()
        assertTrue(stops.isEmpty())

        transcriber.events.tryEmit(TranscriptEvent.Partial("stop"))
        runCurrent()
        assertEquals(listOf("stop"), stops)
        assertTrue(transcriber.cancelled)

        transcriber.events.tryEmit(TranscriptEvent.Partial("stop"))
        runCurrent()
        assertEquals(1, stops.size)
    }

    @Test
    fun `wake phrase can also trigger configured callback`() = runTest {
        val transcriber = FakeTranscriber()
        val stops = mutableListOf<String>()
        val wakes = mutableListOf<String>()
        val listener = listener(
            transcriber,
            stops,
            wakes,
            wakePhrases = listOf("Hey Assistant")
        )
        listener.start()
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("hey assistant"))
        runCurrent()
        assertEquals(listOf("wake"), wakes)
        assertTrue(stops.isEmpty())
    }

    @Test
    fun `engine error restarts capture while running`() = runTest {
        val transcribers = mutableListOf<FakeTranscriber>()
        val stops = mutableListOf<String>()
        val listener = StopCommandListener(
            createTranscriber = {
                FakeTranscriber().also { transcribers += it }
            },
            onStop = { stops += "stop" },
            scope = backgroundScope,
            restartDelayMs = 10L
        )
        listener.start()
        runCurrent()
        assertEquals(1, transcribers.size)

        transcribers[0].events.tryEmit(TranscriptEvent.Error("transient"))
        runCurrent()
        advanceTimeBy(11)
        runCurrent()
        assertEquals(2, transcribers.size)

        transcribers[1].events.tryEmit(TranscriptEvent.Partial("cancel"))
        runCurrent()
        assertEquals(listOf("stop"), stops)
        listener.release()
    }
}
