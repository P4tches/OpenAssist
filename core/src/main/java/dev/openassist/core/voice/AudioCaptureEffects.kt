package dev.openassist.core.voice

import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor

/**
 * Best-effort platform audio preprocessing attached to an AudioRecord session.
 * Effects that the device does not support are simply skipped.
 */
class AudioCaptureEffects private constructor(
    private val effects: List<AudioEffect>
) {
    fun release() {
        effects.forEach { effect ->
            runCatching { effect.enabled = false }
            runCatching { effect.release() }
        }
    }

    companion object {
        fun enable(
            sessionId: Int,
            echoCanceler: Boolean = true,
            autoGainControl: Boolean = true,
            noiseSuppression: Boolean = true
        ): AudioCaptureEffects {
            val active = mutableListOf<AudioEffect>()
            fun add(effect: AudioEffect?) {
                if (effect == null) return
                val enabled = runCatching {
                    effect.enabled = true
                    true
                }.getOrDefault(false)
                if (enabled) active += effect else runCatching { effect.release() }
            }
            if (echoCanceler) {
                add(runCatching { AcousticEchoCanceler.create(sessionId) }.getOrNull())
            }
            if (autoGainControl) {
                add(runCatching { AutomaticGainControl.create(sessionId) }.getOrNull())
            }
            if (noiseSuppression) {
                add(runCatching { NoiseSuppressor.create(sessionId) }.getOrNull())
            }
            return AudioCaptureEffects(active)
        }
    }
}
