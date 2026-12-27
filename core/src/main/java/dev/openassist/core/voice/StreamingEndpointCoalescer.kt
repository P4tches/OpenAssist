package dev.openassist.core.voice

/**
 * Coalesces adjacent recognizer lines that finish close together into a single
 * endpointed utterance, and applies an optional speaker-acceptance filter.
 */
class StreamingEndpointCoalescer(
    private val holdMs: Long = DEFAULT_HOLD_MS,
    private val speakerAcceptor: (FloatArray?) -> Boolean = { true }
) {
    private var lastPartial = ""
    private var completedText = ""
    private var pendingResultText: String? = null
    private var pendingResultAtMs = 0L
    private var lineInProgress = false

    fun onLineText(text: String, emit: (TranscriptEvent) -> Unit) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        lineInProgress = true
        val combined = combineText(completedText, trimmed)
        if (combined != lastPartial) {
            lastPartial = combined
            emit(TranscriptEvent.Partial(combined))
        }
    }

    fun onLineCompleted(
        text: String,
        audio: FloatArray?,
        nowMs: Long,
        emit: (TranscriptEvent) -> Unit
    ) {
        val trimmed = text.trim()
        lineInProgress = false
        lastPartial = ""
        if (!speakerAcceptor(audio)) {
            emit(TranscriptEvent.Partial(completedText))
            return
        }
        if (trimmed.isNotEmpty()) {
            completedText = combineText(completedText, trimmed)
            pendingResultText = completedText
            pendingResultAtMs = nowMs
        }
    }

    fun checkReady(nowMs: Long, emit: (TranscriptEvent) -> Unit) {
        if (lineInProgress) return
        val finalText = pendingResultText ?: return
        if (nowMs - pendingResultAtMs >= holdMs) {
            emit(TranscriptEvent.Result(finalText, confidence = null))
            pendingResultText = null
            completedText = ""
            lastPartial = ""
        }
    }

    fun reset() {
        lastPartial = ""
        completedText = ""
        pendingResultText = null
        pendingResultAtMs = 0L
        lineInProgress = false
    }

    private fun combineText(first: String, second: String): String =
        listOf(first, second).filter { it.isNotBlank() }.joinToString(" ")

    companion object {
        const val DEFAULT_HOLD_MS = 900L
    }
}
