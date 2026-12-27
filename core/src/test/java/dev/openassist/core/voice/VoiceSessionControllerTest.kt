package dev.openassist.core.voice

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSessionControllerTest {
    private class FakeTranscriber : StreamingTranscriber {
        val events = MutableSharedFlow<TranscriptEvent>(extraBufferCapacity = 32)
        var cancelled = false
        override fun start(): Flow<TranscriptEvent> = events
        override fun stop() = Unit
        override fun cancel() {
            cancelled = true
        }
    }

    private class RecordingListener : VoiceSessionController.Listener {
        val interrupts = mutableListOf<String>()
        val utterances = mutableListOf<String>()
        val dismissals = mutableListOf<String>()
        var noSpeech = 0
        val errors = mutableListOf<String>()
        override fun onInterrupt(partial: String) {
            interrupts += partial
        }
        override fun onUtterance(text: String) {
            utterances += text
        }
        override fun onDismiss(text: String) {
            dismissals += text
        }
        override fun onNoSpeech() {
            noSpeech++
        }
        override fun onError(message: String) {
            errors += message
        }
    }

    private fun TestScope.controller(
        transcriber: FakeTranscriber,
        listener: RecordingListener,
        wakePhrases: List<String> = listOf("Hey Assistant"),
        echoText: () -> String = { "" },
        bargeInEnabled: () -> Boolean = { true },
        requireVerifiedSpeech: () -> Boolean = { false },
        noSpeechTimeoutMs: Long = 6_000L,
        nowMs: () -> Long = { 0L }
    ): VoiceSessionController = VoiceSessionController(
        scope = backgroundScope,
        createTranscriber = { transcriber },
        wakePhrases = { wakePhrases },
        ttsEchoText = echoText,
        bargeInEnabled = bargeInEnabled,
        requireVerifiedSpeech = requireVerifiedSpeech,
        noSpeechTimeoutMs = noSpeechTimeoutMs,
        nowMs = nowMs,
        listener = listener
    )

    @Test
    fun `normal listening emits endpointed utterance`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setConversationActive(true)
        controller.beginListening()
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("what is"))
        runCurrent()
        assertEquals("what is", controller.current.partialText)
        assertTrue(controller.current.listening)

        transcriber.events.tryEmit(TranscriptEvent.Result("what is the time"))
        runCurrent()
        assertEquals(listOf("what is the time"), listener.utterances)
        assertTrue(listener.interrupts.isEmpty())
        assertFalse(controller.current.partialText.isNotEmpty())
    }

    @Test
    fun `speaking user speech interrupts immediately and submits full utterance`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("wait use"))
        runCurrent()
        assertEquals(listOf("wait use"), listener.interrupts)
        assertTrue(controller.current.listening)
        assertEquals("wait use", controller.current.partialText)

        // The assistant stopping must not reset the in-progress barge-in.
        controller.setAssistantState(streaming = false, speaking = false)
        runCurrent()
        assertTrue(controller.current.listening)

        transcriber.events.tryEmit(TranscriptEvent.Result("wait use London instead"))
        runCurrent()
        assertEquals(listOf("wait use London instead"), listener.utterances)
        assertTrue(listener.interrupts.size == 1)
    }

    @Test
    fun `backchannels and echo are ignored while assistant speaks`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener, echoText = { "the weather is sunny" })
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("mm-hmm"))
        transcriber.events.tryEmit(TranscriptEvent.Result("okay"))
        transcriber.events.tryEmit(TranscriptEvent.Partial("weather is"))
        runCurrent()
        assertTrue(listener.interrupts.isEmpty())
        assertTrue(listener.utterances.isEmpty())
        assertFalse(controller.current.listening)
    }

    @Test
    fun `barge in is ignored when disabled but stop still works`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener, bargeInEnabled = { false })
        controller.setAssistantState(streaming = true, speaking = false)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("wait a second"))
        runCurrent()
        assertTrue(listener.interrupts.isEmpty())

        transcriber.events.tryEmit(TranscriptEvent.Partial("stop"))
        runCurrent()
        assertEquals(listOf("stop"), listener.dismissals)
    }

    @Test
    fun `stop phrase interrupts speaking and dismisses`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("stop"))
        runCurrent()
        assertEquals(listOf("stop"), listener.dismissals)
    }

    @Test
    fun `wake phrase interrupts and strips itself from the follow-up query`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("hey assistant"))
        runCurrent()
        assertEquals(listOf(""), listener.interrupts)

        transcriber.events.tryEmit(TranscriptEvent.Partial("hey assistant what is the time"))
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Result("hey assistant what is the time"))
        runCurrent()
        assertEquals(listOf("what is the time"), listener.utterances)
    }

    @Test
    fun `dismiss phrase while listening ends the turn`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setConversationActive(true)
        controller.beginListening()
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Result("never mind"))
        runCurrent()
        assertEquals(listOf("never mind"), listener.dismissals)
    }

    @Test
    fun `no speech timeout fires while listening`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener, noSpeechTimeoutMs = 1_000L)
        controller.setConversationActive(true)
        controller.beginListening()
        runCurrent()

        advanceTimeBy(999)
        runCurrent()
        assertEquals(0, listener.noSpeech)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, listener.noSpeech)
        assertTrue(controller.current.listening)
        controller.stopSession()
        assertTrue(transcriber.cancelled)
    }

    @Test
    fun `cancel listening stops capture when conversation inactive`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.beginListening()
        runCurrent()
        assertTrue(controller.current.capturing)
        controller.cancelListening()
        runCurrent()
        assertTrue(transcriber.cancelled)
        assertFalse(controller.current.capturing)
    }

    @Test
    fun `assistant reply completion rolls into listening when conversation active`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setConversationActive(true)
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()
        controller.setAssistantState(streaming = false, speaking = false)
        runCurrent()
        assertTrue(controller.current.listening)
        transcriber.events.tryEmit(TranscriptEvent.Result("next question"))
        runCurrent()
        assertEquals(listOf("next question"), listener.utterances)
    }

    @Test
    fun `repeated wake phrases interrupt once without submitting remaining phrase`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("Hey Assistant"))
        runCurrent()
        assertEquals(listOf(""), listener.interrupts)
        assertTrue(controller.current.listening)

        transcriber.events.tryEmit(
            TranscriptEvent.Partial("Hey Assistant. Hey Assistant. Hey Assistant.")
        )
        transcriber.events.tryEmit(
            TranscriptEvent.Result("Hey Assistant. Hey Assistant. Hey Assistant.")
        )
        runCurrent()
        assertTrue(listener.utterances.isEmpty())
        assertTrue(controller.current.listening)
    }

    @Test
    fun `exact tts echo does not start barge-in or submit a turn`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(
            transcriber,
            listener,
            echoText = { "No worries. The number you're thinking of is 150 million kilometers." }
        )
        controller.setAssistantState(streaming = true, speaking = true)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("No worries"))
        transcriber.events.tryEmit(TranscriptEvent.Result("No worries."))
        runCurrent()

        assertTrue(listener.interrupts.isEmpty())
        assertTrue(listener.utterances.isEmpty())
        assertEquals(0, listener.dismissals.size)
    }

    @Test
    fun `delayed tts echo after assistant finishes is ignored for echo tail`() = runTest {
        var now = 1_000L
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(
            transcriber,
            listener,
            echoText = { "No worries. The number you're thinking of is 150 million kilometers." },
            nowMs = { now }
        )
        controller.setConversationActive(true)
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()
        controller.setAssistantState(streaming = false, speaking = false)
        runCurrent()
        assertTrue(controller.current.listening)

        now += 6_000L
        transcriber.events.tryEmit(TranscriptEvent.Result("No worries."))
        runCurrent()
        assertTrue(listener.utterances.isEmpty())

        now += VoiceSessionController.ECHO_TAIL_MS
        transcriber.events.tryEmit(TranscriptEvent.Result("what time is it"))
        runCurrent()
        assertEquals(listOf("what time is it"), listener.utterances)
    }

    @Test
    fun `echo final is not submitted when echo reference appears after partial barge-in`() = runTest {
        var echo = ""
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener, echoText = { echo })
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()

        // Simulate a stale/empty reference letting an echo partial start barge-in.
        transcriber.events.tryEmit(TranscriptEvent.Partial("No worries"))
        runCurrent()
        assertEquals(listOf("No worries"), listener.interrupts)

        echo = "No worries. The number you're thinking of is 150 million kilometers."
        transcriber.events.tryEmit(TranscriptEvent.Result("No worries."))
        runCurrent()

        assertTrue(listener.utterances.isEmpty())
        assertTrue(controller.current.listening)
    }

    @Test
    fun `empty partial clears displayed partial while listening`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setConversationActive(true)
        controller.beginListening()
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("background voices"))
        runCurrent()
        assertEquals("background voices", controller.current.partialText)

        transcriber.events.tryEmit(TranscriptEvent.Partial(""))
        runCurrent()
        assertFalse(controller.current.partialText.isNotEmpty())
    }

    @Test
    fun `stray filler word does not trigger barge-in or follow-up`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("so"))
        transcriber.events.tryEmit(TranscriptEvent.Result("so", confidence = 0.9))
        runCurrent()
        assertTrue(listener.interrupts.isEmpty())
        assertTrue(listener.utterances.isEmpty())

        controller.setAssistantState(streaming = false, speaking = false)
        runCurrent()
        transcriber.events.tryEmit(TranscriptEvent.Result("so", confidence = 0.9))
        runCurrent()
        assertTrue(listener.utterances.isEmpty())
    }

    @Test
    fun `verified speech mode ignores partial barge-in and stop but accepts final result`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(
            transcriber,
            listener,
            requireVerifiedSpeech = { true }
        )
        controller.setAssistantState(streaming = false, speaking = true)
        runCurrent()

        transcriber.events.tryEmit(TranscriptEvent.Partial("stop"))
        transcriber.events.tryEmit(TranscriptEvent.Partial("tell me about london"))
        runCurrent()
        assertTrue(listener.dismissals.isEmpty())
        assertTrue(listener.interrupts.isEmpty())

        transcriber.events.tryEmit(TranscriptEvent.Result("tell me about london"))
        runCurrent()
        assertEquals(listOf("tell me about london"), listener.utterances)
        assertEquals(1, listener.interrupts.size)
    }

    @Test
    fun `suspending capture stops microphone while backgrounded and resumes when allowed`() = runTest {
        val transcriber = FakeTranscriber()
        val listener = RecordingListener()
        val controller = controller(transcriber, listener)
        controller.setConversationActive(true)
        controller.beginListening()
        runCurrent()
        assertTrue(controller.current.capturing)

        controller.setCaptureSuspended(true)
        runCurrent()
        assertFalse(controller.current.capturing)
        controller.setCaptureSuspended(false)
        runCurrent()
        assertTrue(controller.current.capturing)
    }
}
