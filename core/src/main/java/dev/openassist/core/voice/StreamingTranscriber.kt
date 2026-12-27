package dev.openassist.core.voice

import kotlinx.coroutines.flow.Flow

/** Events emitted by a continuous, on-device speech transcription stream. */
sealed interface TranscriptEvent {
    /** A live, possibly incomplete transcription of the current utterance. */
    data class Partial(val text: String) : TranscriptEvent

    /** An endpointed utterance ready to submit to the assistant. */
    data class Result(val text: String, val confidence: Double? = null) : TranscriptEvent

    /** Non-recoverable capture/engine failure. */
    data class Error(val message: String) : TranscriptEvent
}

/**
 * Continuous speech-to-text source used for a voice conversation session.
 *
 * Unlike one-shot recognizers, implementers keep the microphone open across
 * assistant thinking/speaking so barge-in can be detected from the same stream
 * that will later deliver the user's utterance.
 */
interface StreamingTranscriber {
    fun start(): Flow<TranscriptEvent>

    /** Flushes/ends the current utterance, if supported. */
    fun stop()

    /** Stops capture and releases resources. Safe to call from any thread. */
    fun cancel()
}
