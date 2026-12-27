package dev.openassist.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.voice.AudioDevices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Streams on-device TTS audio into a single AudioTrack. Synthesis never waits
 * on playback: chunks go into a queue, and a playback worker keeps the track
 * fed while the model synthesizes subsequent chunks and queued sentences.
 */
class OnDeviceTtsBackend(
    context: Context,
    private val onUtteranceDone: (utteranceId: String, success: Boolean) -> Unit
) {
    private data class Utterance(
        val id: String,
        val text: String,
        val spec: TtsModelSpec,
        val sid: Int,
        val generation: Long
    )

    private sealed interface AudioPacket {
        val generation: Long

        data class Pcm(
            val pcm: ShortArray,
            val sampleRate: Int,
            override val generation: Long
        ) : AudioPacket

        data class EndOfUtterance(
            val utteranceId: String,
            override val generation: Long
        ) : AudioPacket
    }

    private data class Completion(
        val id: String,
        val endFrame: Long,
        val generation: Long
    )

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val utteranceQueue = Channel<Utterance>(Channel.UNLIMITED)
    private val audioQueue = Channel<AudioPacket>(Channel.UNLIMITED)
    private val lock = Any()
    @Volatile private var generation = 0L
    @Volatile private var outputDeviceKey: String? = null
    @Volatile private var released = false

    @Volatile private var currentTrack: AudioTrack? = null
    private var currentTrackRate = 0
    private var framesWritten = 0L
    private var pendingUtterances = 0
    private var generating = false
    private var focused = false
    private var focusRequest: AudioFocusRequest? = null
    private var lastActivity = 0L
    private val completions = ArrayDeque<Completion>()

    init {
        scope.launch {
            for (utterance in utteranceQueue) {
                if (utterance.generation != generation) continue
                process(utterance)
            }
        }
        scope.launch { playbackLoop() }
        scope.launch { monitorLoop() }
    }

    fun isPlaying(): Boolean = synchronized(lock) {
        pendingUtterances > 0 || generating
    }

    fun selectOutputDevice(deviceKey: String?) {
        outputDeviceKey = deviceKey?.takeIf { it.isNotBlank() }
    }

    fun preload(spec: TtsModelSpec) {
        if (!TtsModelStore.isReady(appContext, spec)) return
        scope.launch { OnDeviceTtsRuntime.preload(appContext, spec) }
    }

    fun speak(text: String, utteranceId: String, spec: TtsModelSpec, voiceName: String?) {
        val sid = spec.sidForVoice(voiceName)
        synchronized(lock) {
            if (released) return
            pendingUtterances++
            lastActivity = SystemClock.elapsedRealtime()
            utteranceQueue.trySend(
                Utterance(
                    id = utteranceId,
                    text = text,
                    spec = spec,
                    sid = sid,
                    generation = generation
                )
            )
        }
    }

    fun stop() {
        synchronized(lock) {
            generation++
            while (utteranceQueue.tryReceive().isSuccess) {
                // Drain utterances queued before the stop.
            }
            while (audioQueue.tryReceive().isSuccess) {
                // Drain audio queued before the stop.
            }
            completions.clear()
            pendingUtterances = 0
            generating = false
            releaseTrackLocked(flush = true)
            abandonFocusLocked()
            lastActivity = 0L
        }
    }

    fun shutdown() {
        if (released) return
        released = true
        stop()
        scope.cancel()
    }

    private fun process(utterance: Utterance) {
        synchronized(lock) {
            if (utterance.generation != generation) return
            generating = true
            lastActivity = SystemClock.elapsedRealtime()
        }
        val extra = if (utterance.spec.engine == SettingsRepository.TTS_ENGINE_KOKORO) {
            mapOf(
                "min_words_in_sentence" to "2",
                "max_words_in_sentence" to "8"
            )
        } else {
            emptyMap()
        }
        val produced = OnDeviceTtsRuntime.stream(
            appContext,
            utterance.spec,
            utterance.text,
            utterance.sid,
            utterance.spec.speechSpeed,
            extra
        ) { samples, sampleRate ->
            if (utterance.generation != generation) return@stream false
            if (samples.isEmpty() || sampleRate <= 0) return@stream true
            val pcm = ShortArray(samples.size) { i ->
                (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            }
            audioQueue.trySend(AudioPacket.Pcm(pcm, sampleRate, utterance.generation))
            true
        }
        if (utterance.generation != generation) return
        synchronized(lock) {
            if (utterance.generation != generation) return
            generating = false
            lastActivity = SystemClock.elapsedRealtime()
        }
        if (produced) {
            audioQueue.trySend(
                AudioPacket.EndOfUtterance(utterance.id, utterance.generation)
            )
        } else {
            synchronized(lock) {
                if (utterance.generation == generation) {
                    pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
                }
            }
            if (utterance.generation == generation) {
                onUtteranceDone(utterance.id, false)
            }
        }
    }

    private suspend fun playbackLoop() {
        var lead = ArrayDeque<ShortArray>()
        var leadFrames = 0
        var leadRate = 0
        var leadGeneration = -1L

        for (packet in audioQueue) {
            if (packet.generation != generation) {
                lead.clear()
                leadFrames = 0
                leadGeneration = -1L
                continue
            }
            if (leadGeneration != packet.generation) {
                lead.clear()
                leadFrames = 0
                leadGeneration = packet.generation
            }
            when (packet) {
                is AudioPacket.Pcm -> {
                    val track = currentTrack
                    if (track != null) {
                        if (!writeChunk(track, packet.pcm, packet.generation)) {
                            synchronized(lock) {
                                if (currentTrack === track) {
                                    releaseTrackLocked(flush = true)
                                    abandonFocusLocked()
                                }
                            }
                        }
                        continue
                    }
                    leadRate = packet.sampleRate
                    lead.addLast(packet.pcm)
                    leadFrames += packet.pcm.size
                    if (leadFrames >= leadRate * LEAD_BUFFER_SECONDS) {
                        if (startPlayback(lead, leadRate, packet.generation)) {
                            lead.clear()
                            leadFrames = 0
                        } else if (packet.generation == generation) {
                            lead.clear()
                            leadFrames = 0
                        }
                    }
                }
                is AudioPacket.EndOfUtterance -> {
                    if (currentTrack == null) {
                        if (lead.isNotEmpty()) {
                            if (startPlayback(lead, leadRate, packet.generation)) {
                                lead.clear()
                                leadFrames = 0
                            } else if (packet.generation == generation) {
                                lead.clear()
                                leadFrames = 0
                            }
                        }
                    }
                    synchronized(lock) {
                        if (packet.generation == generation) {
                            completions.addLast(
                                Completion(
                                    id = packet.utteranceId,
                                    endFrame = framesWritten,
                                    generation = packet.generation
                                )
                            )
                            lastActivity = SystemClock.elapsedRealtime()
                        }
                    }
                }
            }
        }
    }

    private fun startPlayback(
        chunks: ArrayDeque<ShortArray>,
        sampleRate: Int,
        playGeneration: Long
    ): Boolean {
        if (playGeneration != generation) return true
        val track = synchronized(lock) {
            if (playGeneration != generation) return true
            val created = createTrack(sampleRate) ?: return false
            currentTrack = created
            currentTrackRate = sampleRate
            framesWritten = 0L
            requestFocusLocked()
            runCatching { created.play() }
            created
        }
        val queued = ArrayList<ShortArray>(chunks)
        for (chunk in queued) {
            if (!writeChunk(track, chunk, playGeneration)) return false
        }
        return true
    }

    private fun writeChunk(track: AudioTrack, pcm: ShortArray, playGeneration: Long): Boolean {
        var offset = 0
        while (offset < pcm.size && playGeneration == generation) {
            val chunk = minOf(4096, pcm.size - offset)
            val written = try {
                track.write(pcm, offset, chunk, AudioTrack.WRITE_BLOCKING)
            } catch (_: Exception) {
                -1
            }
            if (written <= 0) return false
            offset += written
        }
        if (playGeneration != generation) return false
        synchronized(lock) {
            if (currentTrack === track) {
                framesWritten += pcm.size
                lastActivity = SystemClock.elapsedRealtime()
            }
        }
        return true
    }

    private suspend fun monitorLoop() {
        while (currentCoroutineContext().isActive) {
            delay(20L)
            val now = SystemClock.elapsedRealtime()
            val ready = mutableListOf<Completion>()
            val failed = mutableListOf<Completion>()
            synchronized(lock) {
                val track = currentTrack
                if (track != null) {
                    val position = runCatching {
                        track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                    }.getOrDefault(0L)
                    while (completions.isNotEmpty()) {
                        val first = completions.first()
                        if (first.generation != generation) {
                            completions.removeFirst()
                            continue
                        }
                        if (position >= first.endFrame) {
                            ready += completions.removeFirst()
                        } else {
                            break
                        }
                    }
                } else if (completions.isNotEmpty()) {
                    val stale = completions.removeFirst()
                    if (stale.generation == generation) {
                        pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
                        failed += stale
                    }
                }
                val idle = pendingUtterances == 0 && !generating &&
                    completions.isEmpty() && track != null &&
                    now - lastActivity >= 350L
                if (idle) {
                    releaseTrackLocked(flush = false)
                    abandonFocusLocked()
                }
            }
            for (completion in failed) {
                if (completion.generation == generation) {
                    onUtteranceDone(completion.id, false)
                }
            }
            for (completion in ready) {
                val shouldNotify = synchronized(lock) {
                    if (completion.generation != generation) {
                        false
                    } else {
                        pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
                        lastActivity = SystemClock.elapsedRealtime()
                        true
                    }
                }
                if (shouldNotify) onUtteranceDone(completion.id, true)
            }
        }
    }

    private fun createTrack(sampleRate: Int): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null
        val bufferBytes = maxOf(minBuffer, 8_192)
        val attributes = audioAttributesLocked()
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            Log.e(TAG, "Could not create AudioTrack", e)
            return null
        }
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return null
        }
        val device = if (!outputDeviceKey.isNullOrBlank()) {
            AudioDevices.resolveOutput(appContext, outputDeviceKey)
        } else {
            null
        }
        if (device != null) runCatching { track.setPreferredDevice(device) }
        return track
    }

    private fun requestFocusLocked() {
        if (focused) return
        val manager = appContext.getSystemService(AudioManager::class.java) ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(audioAttributesLocked())
            .setAcceptsDelayedFocusGain(false)
            .build()
        focused = runCatching {
            manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }.getOrDefault(false)
        if (focused) focusRequest = request
    }

    private fun abandonFocusLocked() {
        val request = focusRequest
        focusRequest = null
        if (focused && request != null) {
            runCatching {
                appContext.getSystemService(AudioManager::class.java)
                    ?.abandonAudioFocusRequest(request)
            }
        }
        focused = false
    }

    private fun audioAttributesLocked(): AudioAttributes {
        val usage = if (outputDeviceKey.isNullOrBlank()) {
            AudioAttributes.USAGE_MEDIA
        } else {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        }
        return AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private fun releaseTrackLocked(flush: Boolean) {
        val track = currentTrack
        currentTrack = null
        currentTrackRate = 0
        framesWritten = 0L
        if (track != null) {
            runCatching { track.pause() }
            if (flush) runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    companion object {
        private const val TAG = "OnDeviceTtsBackend"
        private const val LEAD_BUFFER_SECONDS = 1.0f
    }
}
