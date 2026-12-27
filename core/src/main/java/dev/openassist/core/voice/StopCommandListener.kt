package dev.openassist.core.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Matches short, wake-word-free stop commands such as "stop" or "cancel". */
object StopCommandPhrase {
    private val exact = setOf(
        "stop",
        "stop it",
        "stop now",
        "stop please",
        "cancel",
        "cancel it",
        "dismiss",
        "shut up",
        "be quiet",
        "quiet",
        "enough",
        "that's enough",
        "thats enough",
        "ok stop",
        "okay stop"
    )

    fun matches(text: String): Boolean {
        val normalized = text.lowercase()
            .replace(Regex("[^a-z0-9' ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isEmpty()) return false
        if (normalized in exact) return true
        val words = normalized.split(' ')
        if (words.size > 4) return false
        return normalized.startsWith("stop ") ||
            normalized.startsWith("cancel ") ||
            normalized.startsWith("dismiss ")
    }
}

/** Matches the configured wake phrase during an active TTS/stream interruption window. */
object WakePhraseMatcher {
    fun matches(text: String, wakePhrase: String): Boolean {
        val phrase = normalize(wakePhrase)
        if (phrase.length < 3) return false
        val normalized = normalize(text)
        if (normalized.isEmpty()) return false
        val pattern = Regex("(^|\\s)" + Regex.escape(phrase) + "(\\s|$)")
        return pattern.containsMatchIn(normalized)
    }

    private fun normalize(text: String): String = text.lowercase()
        .replace(Regex("[^a-z0-9' ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

enum class VoiceCommand {
    STOP,
    WAKE
}

/**
 * Short-lived offline speech listener that watches a continuous transcription
 * stream for a wake-word-free "stop" command and optionally configured wake
 * phrases while an alert/audible surface is active.
 */
class StopCommandListener(
    private val createTranscriber: () -> StreamingTranscriber,
    private val wakePhrasesProvider: () -> List<String> = { emptyList() },
    private val onWake: () -> Unit = {},
    private val onStop: () -> Unit,
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val restartDelayMs: Long = 300L
) {
    private var running = false
    private var triggered = false
    private var generation = 0
    private var captureJob: Job? = null
    private var activeTranscriber: StreamingTranscriber? = null

    fun start() {
        if (running) return
        running = true
        triggered = false
        generation++
        launchCapture()
    }

    fun stop() {
        running = false
        generation++
        stopCapture()
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun launchCapture() {
        if (!running || triggered) return
        val transcriber = createTranscriber()
        activeTranscriber = transcriber
        captureJob = scope.launch {
            try {
                transcriber.start().collect { event ->
                    when (event) {
                        is TranscriptEvent.Partial -> handleText(event.text)
                        is TranscriptEvent.Result -> handleText(event.text)
                        is TranscriptEvent.Error -> scheduleRestart()
                    }
                }
                if (running && !triggered) scheduleRestart()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (running && !triggered) scheduleRestart()
            } finally {
                if (activeTranscriber === transcriber) {
                    activeTranscriber = null
                    captureJob = null
                }
            }
        }
    }

    private fun scheduleRestart() {
        if (!running || triggered) return
        val expected = ++generation
        val transcriber = activeTranscriber
        activeTranscriber = null
        runCatching { transcriber?.cancel() }
        scope.launch {
            if (restartDelayMs > 0) delay(restartDelayMs)
            if (!running || triggered || expected != generation) return@launch
            launchCapture()
        }
    }

    private fun stopCapture() {
        val transcriber = activeTranscriber
        activeTranscriber = null
        runCatching { transcriber?.cancel() }
        captureJob?.cancel()
        captureJob = null
    }

    private fun handleText(text: String): Boolean {
        if (triggered) return true
        if (StopCommandPhrase.matches(text)) {
            trigger(VoiceCommand.STOP)
            return true
        }
        if (wakePhrasesProvider().any { phrase ->
                phrase.isNotBlank() && WakePhraseMatcher.matches(text, phrase)
            }
        ) {
            trigger(VoiceCommand.WAKE)
            return true
        }
        return false
    }

    private fun trigger(command: VoiceCommand) {
        if (triggered) return
        triggered = true
        running = false
        generation++
        stopCapture()
        when (command) {
            VoiceCommand.STOP -> onStop()
            VoiceCommand.WAKE -> onWake()
        }
    }
}
