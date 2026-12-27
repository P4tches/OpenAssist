package dev.openassist.core.wake

import kotlin.math.sqrt

/**
 * Lightweight energy gate that keeps the KWS model from decoding silence.
 *
 * It uses an adaptive noise floor with hysteresis: once speech starts, audio
 * keeps flowing for [hangoverMs] after the last loud chunk so pauses inside the
 * wake phrase are not split. A small pre-roll buffer is maintained by the
 * caller and flushed on [Action.SPEECH_START] so the onset of the phrase is
 * still fed to the model.
 */
class WakeSpeechGate(
    private val minSpeechRms: Double = 120.0,
    private val noiseMultiplier: Double = 2.5,
    private val initialNoiseFloorRms: Double = 50.0,
    private val noiseAdaptation: Double = 0.03,
    private val hangoverMs: Long = 600L
) {
    enum class Action {
        /** Quiet chunk: withhold from the KWS stream. */
        SILENCE,
        /** Speech just started: flush pre-roll before live audio. */
        SPEECH_START,
        /** Speech (or hangover) continues: feed the chunk normally. */
        SPEECH,
        /** Speech ended: reset the KWS stream and start a fresh pre-roll. */
        SPEECH_END
    }

    private var noiseFloorRms = initialNoiseFloorRms.coerceAtLeast(1.0)
    private var speechActive = false
    private var lastSpeechAtMs = 0L

    /** True when the most recent chunk itself was above the speech threshold. */
    var lastChunkSpeech: Boolean = false
        private set

    fun reset() {
        noiseFloorRms = initialNoiseFloorRms.coerceAtLeast(1.0)
        speechActive = false
        lastSpeechAtMs = 0L
        lastChunkSpeech = false
    }

    fun onChunk(samples: ShortArray, count: Int, nowMs: Long): Action {
        val n = minOf(count, samples.size)
        if (n <= 0) {
            lastChunkSpeech = false
            return if (speechActive) Action.SPEECH else Action.SILENCE
        }
        val rms = rms(samples, n)
        val threshold = maxOf(minSpeechRms, noiseFloorRms * noiseMultiplier)
        val isSpeech = rms >= threshold
        lastChunkSpeech = isSpeech
        if (isSpeech) {
            lastSpeechAtMs = nowMs
            if (!speechActive) {
                speechActive = true
                return Action.SPEECH_START
            }
            return Action.SPEECH
        }
        if (speechActive) {
            if (nowMs - lastSpeechAtMs <= hangoverMs) {
                return Action.SPEECH
            }
            speechActive = false
            updateNoiseFloor(rms)
            return Action.SPEECH_END
        }
        updateNoiseFloor(rms)
        return Action.SILENCE
    }

    private fun updateNoiseFloor(rms: Double) {
        noiseFloorRms = (noiseFloorRms * (1.0 - noiseAdaptation) + rms * noiseAdaptation)
            .coerceAtLeast(1.0)
    }

    private fun rms(samples: ShortArray, count: Int): Double {
        var sum = 0.0
        for (i in 0 until count) {
            val value = samples[i].toDouble()
            sum += value * value
        }
        return sqrt(sum / count)
    }
}
