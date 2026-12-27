package dev.openassist.core.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class VoiceSessionState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING
}

data class VoiceSessionSnapshot(
    val state: VoiceSessionState = VoiceSessionState.IDLE,
    val capturing: Boolean = false,
    val partialText: String = ""
) {
    val listening: Boolean get() = state == VoiceSessionState.LISTENING
    val busy: Boolean
        get() = state == VoiceSessionState.THINKING || state == VoiceSessionState.SPEAKING
}

/**
 * Owns the continuous on-device transcription stream for one chat screen and
 * turns its partial/final results into session actions:
 * normal turns, stop/dismiss, wake-phrase interruption, and full barge-in.
 */
class VoiceSessionController(
    private val scope: CoroutineScope,
    private val createTranscriber: () -> StreamingTranscriber,
    private val wakePhrases: () -> List<String> = { emptyList() },
    private val ttsEchoText: () -> String = { "" },
    private val bargeInEnabled: () -> Boolean = { true },
    private val autoFollowUpEnabled: () -> Boolean = { true },
    private val requireVerifiedSpeech: () -> Boolean = { false },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val noSpeechTimeoutMs: Long = 6_000L,
    private val listener: Listener
) {
    interface Listener {
        /** Stop the current assistant response/TTS immediately (barge-in or wake). */
        fun onInterrupt(partial: String)

        /** An endpointed utterance should be submitted as the next user turn. */
        fun onUtterance(text: String)

        /** A stop/dismiss command was recognized. */
        fun onDismiss(text: String)

        /** No speech was heard for the configured timeout while listening. */
        fun onNoSpeech()

        fun onError(message: String)
    }

    private val _snapshot = MutableStateFlow(VoiceSessionSnapshot())
    val snapshot: StateFlow<VoiceSessionSnapshot> = _snapshot.asStateFlow()
    val current: VoiceSessionSnapshot get() = _snapshot.value

    private var conversationActive = false
    private var assistantStreaming = false
    private var assistantSpeaking = false
    private var awaitingAssistant = false
    private var state = VoiceSessionState.IDLE
    private var partialText = ""
    private var interrupted = false
    private var wakeStrip = false
    private var wakeInterrupted = false
    private var autoFollowUp = false
    private var lastAssistantEndedAtMs = 0L
    private var dismissed = false
    private var lastEmittedPartial = ""
    private var lastResult = ""

    private var captureJob: Job? = null
    private var noSpeechJob: Job? = null
    private var activeTranscriber: StreamingTranscriber? = null
    private var disposed = false
    private var captureSuspended = false

    private val assistantBusy: Boolean
        get() = assistantStreaming || assistantSpeaking || awaitingAssistant ||
            state == VoiceSessionState.THINKING || state == VoiceSessionState.SPEAKING

    private val shouldCapture: Boolean
        get() = conversationActive || assistantBusy

    fun setConversationActive(active: Boolean) {
        conversationActive = active
        if (active) ensureCapture() else stopCaptureIfIdle()
        publish()
    }

    fun setAssistantState(streaming: Boolean, speaking: Boolean) {
        val wasBusy = assistantBusy
        awaitingAssistant = false
        assistantStreaming = streaming
        assistantSpeaking = speaking
        val busyNow = assistantStreaming || assistantSpeaking
        if (busyNow) {
            awaitingAssistant = false
            if (!wasBusy) {
                interrupted = false
                wakeInterrupted = false
                dismissed = false
                wakeStrip = false
                partialText = ""
                lastEmittedPartial = ""
            }
            state = if (speaking) VoiceSessionState.SPEAKING else VoiceSessionState.THINKING
            cancelNoSpeechTimer()
            ensureCapture()
        } else if (wasBusy && !busyNow) {
            lastAssistantEndedAtMs = nowMs()
            if (state == VoiceSessionState.LISTENING) {
                // Barge-in is in progress: keep capturing the user's utterance.
            } else if (conversationActive && autoFollowUpEnabled()) {
                interrupted = false
                wakeInterrupted = false
                dismissed = false
                wakeStrip = false
                autoFollowUp = true
                partialText = ""
                lastEmittedPartial = ""
                state = VoiceSessionState.LISTENING
                ensureCapture()
                armNoSpeechTimer()
            } else {
                interrupted = false
                wakeInterrupted = false
                dismissed = false
                wakeStrip = false
                autoFollowUp = false
                state = VoiceSessionState.IDLE
                stopCaptureIfIdle()
            }
        }
        publish()
    }

    fun beginListening() {
        if (disposed) return
        partialText = ""
        lastEmittedPartial = ""
        lastResult = ""
        interrupted = false
        wakeInterrupted = false
        dismissed = false
        wakeStrip = false
        autoFollowUp = false
        state = VoiceSessionState.LISTENING
        ensureCapture()
        armNoSpeechTimer()
        publish()
    }

    /** Re-arms the no-speech timeout while already in the listening state. */
    fun armListeningTimer() {
        if (state == VoiceSessionState.LISTENING) {
            armNoSpeechTimer()
            publish()
        }
    }

    fun cancelListening() {
        if (state != VoiceSessionState.LISTENING) return
        state = VoiceSessionState.IDLE
        partialText = ""
        lastEmittedPartial = ""
        interrupted = false
        wakeInterrupted = false
        dismissed = false
        wakeStrip = false
        autoFollowUp = false
        cancelNoSpeechTimer()
        stopCaptureIfIdle()
        publish()
    }

    fun stopSession() {
        conversationActive = false
        state = VoiceSessionState.IDLE
        partialText = ""
        lastEmittedPartial = ""
        lastResult = ""
        interrupted = false
        wakeInterrupted = false
        dismissed = false
        wakeStrip = false
        autoFollowUp = false
        awaitingAssistant = false
        cancelNoSpeechTimer()
        stopCapture()
        publish()
    }

    fun setCaptureSuspended(suspended: Boolean) {
        if (disposed || captureSuspended == suspended) return
        captureSuspended = suspended
        if (suspended) {
            cancelNoSpeechTimer()
            stopCapture()
        } else if (shouldCapture) {
            ensureCapture()
            if (state == VoiceSessionState.LISTENING) armNoSpeechTimer()
        }
        publish()
    }

    fun restartCapture() {
        if (!shouldCapture || disposed) return
        val wasListening = state == VoiceSessionState.LISTENING
        stopCapture()
        ensureCapture()
        if (wasListening) armNoSpeechTimer()
        publish()
    }

    fun dispose() {
        disposed = true
        conversationActive = false
        cancelNoSpeechTimer()
        stopCapture()
    }

    private fun publish() {
        _snapshot.value = VoiceSessionSnapshot(
            state = state,
            capturing = captureJob?.isActive == true,
            partialText = partialText
        )
    }

    private fun ensureCapture() {
        if (disposed || captureSuspended || captureJob?.isActive == true) return
        val transcriber = createTranscriber()
        activeTranscriber = transcriber
        captureJob = scope.launch {
            try {
                transcriber.start().collect { event -> handleEvent(event) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Speech recognition failed")
            } finally {
                if (activeTranscriber === transcriber) {
                    activeTranscriber = null
                    captureJob = null
                    publish()
                }
            }
        }
        publish()
    }

    private fun stopCapture() {
        cancelNoSpeechTimer()
        activeTranscriber?.let { transcriber ->
            activeTranscriber = null
            runCatching { transcriber.cancel() }
        }
        captureJob?.cancel()
        captureJob = null
    }

    private fun stopCaptureIfIdle() {
        if (!shouldCapture) stopCapture()
    }

    private fun handleEvent(event: TranscriptEvent) {
        when (event) {
            is TranscriptEvent.Partial -> handleText(event.text, final = false, confidence = null)
            is TranscriptEvent.Result -> handleText(event.text, final = true, confidence = event.confidence)
            is TranscriptEvent.Error -> fail(event.message)
        }
    }

    private fun handleText(rawText: String, final: Boolean, confidence: Double?) {
        val text = rawText.trim()
        if (text.isEmpty()) {
            if (final || partialText.isNotEmpty()) {
                partialText = ""
                publish()
            }
            return
        }
        if (final && text == lastResult) return
        if (final) lastResult = text

        val phrases = wakePhrases()
        val wakeDetected = phrases.any { phrase ->
            phrase.isNotBlank() && WakePhraseMatcher.matches(text, phrase)
        }

        if (assistantBusy) {
            handleAssistantBusyText(text, final, wakeDetected, confidence)
            return
        }

        if (state != VoiceSessionState.LISTENING) return

        if (wakeDetected) wakeStrip = true
        val display = if (wakeStrip) BargeInPolicy.stripWakePhrase(text, phrases) else text
        val echoReference = ttsEchoText()
        if (!wakeDetected &&
            echoReference.isNotBlank() &&
            nowMs() - lastAssistantEndedAtMs in 0..ECHO_TAIL_MS &&
            BargeInPolicy.isEcho(display, echoReference)
        ) {
            return
        }

        if (!final) {
            if (display.isBlank()) return
            partialText = display
            armNoSpeechTimer()
            if (display != lastEmittedPartial) {
                lastEmittedPartial = display
                publish()
            }
            return
        }

        if (BargeInPolicy.isDismissCommand(text) ||
            (wakeStrip && display.isNotBlank() && BargeInPolicy.isDismissCommand(display))
        ) {
            partialText = ""
            publish()
            listener.onDismiss(text)
            return
        }
        if (wakeStrip && display.isBlank()) {
            // Wake phrase by itself while already listening: keep waiting.
            partialText = ""
            publish()
            armNoSpeechTimer()
            return
        }
        val utterance = display.trim()
        if (utterance.isBlank()) return
        if (BargeInPolicy.isDismissCommand(utterance)) {
            partialText = ""
            publish()
            listener.onDismiss(utterance)
            return
        }
        if (!UtteranceFilter.shouldAccept(utterance, confidence, autoFollowUp && !wakeDetected)) {
            partialText = ""
            lastEmittedPartial = ""
            wakeStrip = false
            publish()
            armNoSpeechTimer()
            return
        }
        partialText = ""
        lastEmittedPartial = ""
        wakeStrip = false
        awaitingAssistant = true
        state = VoiceSessionState.THINKING
        cancelNoSpeechTimer()
        publish()
        listener.onUtterance(utterance)
    }

    private fun handleAssistantBusyText(
        text: String,
        final: Boolean,
        wakeDetected: Boolean,
        confidence: Double?
    ) {
        if (dismissed) return
        // When a speaker gate is active, partial results are unverified; only
        // act on endpointed results that already passed the speaker check.
        if (!final && requireVerifiedSpeech()) return
        val phrases = wakePhrases()
        if (StopCommandPhrase.matches(text)) {
            dismissed = true
            partialText = ""
            publish()
            listener.onDismiss(text)
            return
        }

        if (wakeDetected && !wakeInterrupted) {
            wakeInterrupted = true
            interrupted = true
            wakeStrip = true
            state = VoiceSessionState.LISTENING
            partialText = BargeInPolicy.stripWakePhrase(text, phrases)
            lastEmittedPartial = partialText
            cancelNoSpeechTimer()
            publish()
            listener.onInterrupt(partialText)
            if (final) {
                val remainder = BargeInPolicy.stripWakePhrase(text, phrases)
                if (remainder.isNotBlank()) submitUtterance(remainder)
                else {
                    armNoSpeechTimer()
                    publish()
                }
            }
            return
        }

        if (wakeInterrupted) {
            if (wakeDetected) wakeStrip = true
            val display = if (wakeStrip) BargeInPolicy.stripWakePhrase(text, phrases) else text
            if (!final) {
                if (display.isBlank()) return
                partialText = display
                lastEmittedPartial = display
                publish()
                return
            }
            if (display.isBlank()) {
                partialText = ""
                publish()
                armNoSpeechTimer()
                return
            }
            if (!UtteranceFilter.shouldAccept(display, confidence, autoFollowUp = false)) {
                partialText = ""
                publish()
                armNoSpeechTimer()
                return
            }
            submitUtterance(display.trim())
            return
        }

        if (interrupted) {
            if (!final) {
                if (text != lastEmittedPartial) {
                    partialText = text
                    lastEmittedPartial = text
                    publish()
                }
                return
            }
            if (isEchoText(text)) {
                // A stale echo reference let an echo start barge-in; do not
                // submit its completed line as a user turn.
                interrupted = false
                partialText = ""
                lastEmittedPartial = ""
                publish()
                armNoSpeechTimer()
                return
            }
            submitUtterance(text)
            return
        }

        val enabled = bargeInEnabled()
        val echoText = ttsEchoText()
        if (!BargeInPolicy.shouldBargeIn(text, echoText, enabled)) return
        // Reject noise/filler hallucinations (e.g. a stray "so") before barge-in.
        if (!UtteranceFilter.shouldAccept(text, confidence, autoFollowUp = true)) return

        interrupted = true
        state = VoiceSessionState.LISTENING
        partialText = text
        lastEmittedPartial = text
        cancelNoSpeechTimer()
        if (final) {
            publish()
            listener.onInterrupt(text)
            submitUtterance(text)
        } else {
            publish()
            listener.onInterrupt(text)
        }
    }

    private fun isEchoText(text: String): Boolean {
        if (BargeInPolicy.tokens(text).size < 2) return false
        val reference = ttsEchoText()
        return reference.isNotBlank() && BargeInPolicy.isEcho(text, reference)
    }

    private fun submitUtterance(text: String) {
        val utterance = text.trim()
        if (utterance.isBlank()) return
        partialText = ""
        lastEmittedPartial = ""
        lastResult = ""
        interrupted = false
        wakeInterrupted = false
        dismissed = false
        wakeStrip = false
        autoFollowUp = false
        awaitingAssistant = true
        state = VoiceSessionState.THINKING
        cancelNoSpeechTimer()
        publish()
        listener.onUtterance(utterance)
    }

    private fun fail(message: String) {
        cancelNoSpeechTimer()
        stopCapture()
        state = VoiceSessionState.IDLE
        partialText = ""
        conversationActive = false
        awaitingAssistant = false
        publish()
        listener.onError(message)
    }

    private fun armNoSpeechTimer() {
        cancelNoSpeechTimer()
        if (noSpeechTimeoutMs <= 0) return
        noSpeechJob = scope.launch {
            delay(noSpeechTimeoutMs)
            if (state == VoiceSessionState.LISTENING && partialText.isBlank() && !assistantBusy) {
                listener.onNoSpeech()
                if (state == VoiceSessionState.LISTENING) armNoSpeechTimer()
            }
        }
    }

    private fun cancelNoSpeechTimer() {
        noSpeechJob?.cancel()
        noSpeechJob = null
    }

    companion object {
        /** How long delayed STT endpoints from TTS audio can still be rejected as echo. */
        const val ECHO_TAIL_MS = 10_000L
    }
}
