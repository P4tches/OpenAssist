package dev.openassist.core.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.openassist.core.voice.AudioDevices
import kotlin.math.sqrt

data class GuidedRecording(
    val pcm: ShortArray,
    val speechDetected: Boolean,
    val durationMs: Int
)

/**
 * Fixed-duration 16 kHz mono enrollment recorder plus a guided recording mode
 * that waits for speech and stops shortly after the phrase ends. Call off the
 * main thread.
 */
class WakeWordRecorder(
    private val context: Context? = null,
    private val inputDeviceKey: String? = null,
    private val sampleRate: Int = 16_000
) {
    @SuppressLint("MissingPermission")
    fun record(durationMs: Int = 2_400): ShortArray {
        val totalSamples = sampleRate * durationMs / 1000
        val recorder = openRecorder() ?: return ShortArray(0)
        val output = ShortArray(totalSamples)
        val chunk = ShortArray(1024)
        var readTotal = 0
        try {
            recorder.startRecording()
            while (readTotal < totalSamples) {
                val want = minOf(chunk.size, totalSamples - readTotal)
                val read = recorder.read(chunk, 0, want)
                if (read <= 0) break
                System.arraycopy(chunk, 0, output, readTotal, read)
                readTotal += read
            }
        } finally {
            try {
                recorder.stop()
            } catch (_: Exception) {
            }
            recorder.release()
        }
        return output.copyOf(readTotal)
    }

    /**
     * Records one calibration attempt, reporting live input level and stopping
     * automatically after a short silence once speech is heard. Returns
     * [GuidedRecording.speechDetected] = false when no usable speech arrived.
     */
    @SuppressLint("MissingPermission")
    fun recordGuided(
        maxDurationMs: Int = 5_000,
        silenceAfterSpeechMs: Long = 700L,
        minSpeechMs: Int = 250,
        onLevel: (Float) -> Unit = {},
        onSpeechChanged: (Boolean) -> Unit = {}
    ): GuidedRecording {
        val maxSamples = sampleRate * maxDurationMs / 1000
        val minSpeechSamples = sampleRate * minSpeechMs / 1000
        val recorder = openRecorder() ?: return GuidedRecording(ShortArray(0), false, 0)
        val chunk = ShortArray(800)
        val output = ShortArray(maxSamples)
        val gate = WakeSpeechGate(hangoverMs = silenceAfterSpeechMs)
        var readTotal = 0
        var firstSpeechSample = -1
        var speechSamples = 0
        try {
            recorder.startRecording()
            while (readTotal < maxSamples) {
                val want = minOf(chunk.size, maxSamples - readTotal)
                val read = try {
                    recorder.read(chunk, 0, want)
                } catch (_: Exception) {
                    -1
                }
                if (read <= 0) break
                val chunkStart = readTotal
                System.arraycopy(chunk, 0, output, chunkStart, read)
                readTotal += read

                var sum = 0.0
                for (i in 0 until read) {
                    val value = chunk[i].toDouble()
                    sum += value * value
                }
                val rms = sqrt(sum / read)
                runCatching {
                    onLevel((rms / 6_000.0).toFloat().coerceIn(0f, 1f))
                }

                val nowMs = chunkStart.toLong() * 1000L / sampleRate
                val action = gate.onChunk(chunk, read, nowMs)
                if (gate.lastChunkSpeech) speechSamples += read
                when (action) {
                    WakeSpeechGate.Action.SPEECH_START -> {
                        if (firstSpeechSample < 0) firstSpeechSample = chunkStart
                        speechSamples = if (gate.lastChunkSpeech) read else 0
                        runCatching { onSpeechChanged(true) }
                    }
                    WakeSpeechGate.Action.SPEECH_END -> {
                        if (speechSamples < minSpeechSamples) {
                            // A brief noise blip, not a spoken attempt; keep listening.
                            firstSpeechSample = -1
                            speechSamples = 0
                            runCatching { onSpeechChanged(false) }
                        } else {
                            break
                        }
                    }
                    else -> Unit
                }
            }
        } finally {
            try {
                recorder.stop()
            } catch (_: Exception) {
            }
            recorder.release()
            runCatching { onLevel(0f) }
            runCatching { onSpeechChanged(false) }
        }
        if (firstSpeechSample < 0 || speechSamples < minSpeechSamples) {
            return GuidedRecording(ShortArray(0), false, 0)
        }
        val trimStart = (firstSpeechSample - sampleRate / 4).coerceAtLeast(0)
        val pcm = output.copyOfRange(trimStart, readTotal)
        return GuidedRecording(
            pcm = pcm,
            speechDetected = true,
            durationMs = pcm.size * 1000 / sampleRate
        )
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, sampleRate / 2)
            )
        } catch (_: Exception) {
            return null
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }
        if (context != null && !inputDeviceKey.isNullOrBlank()) {
            AudioDevices.resolveInput(context, inputDeviceKey)?.let { device ->
                runCatching { recorder.setPreferredDevice(device) }
            }
        }
        return recorder
    }
}
