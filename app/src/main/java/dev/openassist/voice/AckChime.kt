package dev.openassist.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.voice.AudioDevices
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Plays a short synthesized acknowledgement through the selected output
 * device. The user can choose Ding, Bong, or the combined Ding-bong chime.
 */
class AckChime(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var outputDeviceKey: String? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var generation = 0
    @Volatile private var soundId: String = SettingsRepository.DEFAULT_CHIME_SOUND

    fun selectOutputDevice(deviceKey: String?) {
        outputDeviceKey = deviceKey?.takeIf { it.isNotBlank() }
    }

    fun selectSound(sound: String?) {
        soundId = SettingsRepository.normalizeChimeSound(sound)
    }

    fun play() {
        stop()
        val chime = waveformFor(soundId)
        val track = try {
            createTrack(chime.samples)
        } catch (_: Exception) {
            return
        }
        val started = try {
            track.play()
            true
        } catch (_: Exception) {
            false
        }
        if (!started) {
            runCatching { track.release() }
            return
        }
        activeTrack = track
        val current = generation
        mainHandler.postDelayed({
            if (generation == current) stop()
        }, chime.durationMs + 250L)
    }

    fun stop() {
        generation++
        val track = activeTrack
        activeTrack = null
        if (track != null) {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    fun shutdown() {
        stop()
    }

    private fun createTrack(samples: ShortArray): AudioTrack {
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(samples.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        val device = AudioDevices.resolveOutput(appContext, outputDeviceKey)
        if (device != null) {
            runCatching { track.preferredDevice = device }
        }
        val written = track.write(samples, 0, samples.size)
        if (written <= 0) {
            runCatching { track.release() }
            throw IllegalStateException("Could not write chime samples")
        }
        return track
    }

    private data class Tone(
        val frequencyHz: Double,
        val startMs: Double,
        val durationMs: Double,
        val decayMs: Double,
        val gain: Double
    )

    private data class ChimeWaveform(
        val samples: ShortArray,
        val durationMs: Long
    )

    companion object {
        private const val SAMPLE_RATE = 44_100

        private val dingTones = listOf(
            Tone(1318.51, 0.0, 300.0, 100.0, 0.46)
        )
        private val bongTones = listOf(
            Tone(523.25, 0.0, 520.0, 180.0, 0.54)
        )
        // A soft descending "ding-bong": high note first, lower note after.
        private val dingBongTones = listOf(
            Tone(1318.51, 0.0, 280.0, 90.0, 0.42),
            Tone(659.25, 135.0, 420.0, 150.0, 0.48)
        )

        private val waveforms: Map<String, ChimeWaveform> by lazy {
            mapOf(
                SettingsRepository.CHIME_SOUND_DING to buildWaveform(380L, dingTones),
                SettingsRepository.CHIME_SOUND_BONG to buildWaveform(580L, bongTones),
                SettingsRepository.CHIME_SOUND_DING_BONG to buildWaveform(560L, dingBongTones)
            )
        }

        private fun waveformFor(soundId: String): ChimeWaveform {
            val normalized = SettingsRepository.normalizeChimeSound(soundId)
            return waveforms[normalized] ?: waveforms.getValue(SettingsRepository.DEFAULT_CHIME_SOUND)
        }

        private fun buildWaveform(durationMs: Long, tones: List<Tone>): ChimeWaveform {
            val totalSamples = (SAMPLE_RATE * durationMs / 1000L).toInt()
            val samples = ShortArray(totalSamples)
            val attackSeconds = 0.006
            for (index in samples.indices) {
                val timeSeconds = index.toDouble() / SAMPLE_RATE
                var value = 0.0
                for (tone in tones) {
                    val start = tone.startMs / 1000.0
                    val duration = tone.durationMs / 1000.0
                    val t = timeSeconds - start
                    if (t < 0.0 || t > duration) continue
                    val attack = (t / attackSeconds).coerceAtMost(1.0)
                    val release = ((duration - t) / 0.025).coerceAtMost(1.0).coerceAtLeast(0.0)
                    val decay = exp(-t * 1000.0 / tone.decayMs)
                    val fundamental = sin(2.0 * PI * tone.frequencyHz * t)
                    val harmonic = sin(2.0 * PI * tone.frequencyHz * 2.0 * t) * 0.22
                    value += (fundamental + harmonic) * attack * release * decay * tone.gain
                }
                samples[index] = (value.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
            }
            return ChimeWaveform(samples, durationMs)
        }
    }
}
