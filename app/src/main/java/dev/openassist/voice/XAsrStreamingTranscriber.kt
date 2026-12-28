package dev.openassist.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import dev.openassist.core.voice.AudioCaptureEffects
import dev.openassist.core.voice.AudioDevices
import dev.openassist.core.voice.StreamingTranscriber
import dev.openassist.core.voice.TranscriptEvent
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Continuous streaming speech recognizer backed by the X-ASR-zh-en Zipformer2
 * transducer via sherpa-onnx. Keeps the same AudioRecord stream open while the
 * assistant thinks/speaks so partial results can trigger barge-in.
 */
class XAsrStreamingTranscriber(
    context: Context,
    private val inputDeviceKeyProvider: () -> String? = { null },
    private val modelIdProvider: () -> String? = { XAsrModels.DEFAULT_ID },
    private val assistantSpeakingProvider: () -> Boolean = { false },
    private val debugSaveAudioProvider: () -> Boolean = { false },
    private val sampleRate: Int = 16_000
) : StreamingTranscriber {
    private val appContext = context.applicationContext
    private val cancelled = AtomicBoolean(false)

    @Volatile
    private var recorder: AudioRecord? = null

    override fun start(): Flow<TranscriptEvent> = flow {
        cancelled.set(false)
        val spec = XAsrModels.resolveForUse(appContext, modelIdProvider())
        val recognizer = try {
            XAsrEngine.get(appContext, spec)
        } catch (e: Exception) {
            emit(TranscriptEvent.Error("Could not start X-ASR recognizer: ${e.message ?: "unknown error"}"))
            return@flow
        }
        val stream = recognizer.createStream()
        val handoffSamples = if (WakeAudioHandoff.claim()) {
            WakeAudioHandoff.awaitProducerFinished(1_500)
            WakeAudioHandoff.drain()
        } else {
            ShortArray(0)
        }
        var holder: RecorderHolder? = null
        var currentSource = -1
        var lastSpeakingAtMs = 0L
        var debugRecorder: DebugAudioRecorder? = null
        var lastPartialText = ""
        val utteranceChunks = ArrayList<ShortArray>()
        var utteranceSamples = 0
        val maxUtteranceSamples = sampleRate * 20

        val latencyTag = "OpenAssistLatency"
        val loopStartedAtMs = SystemClock.elapsedRealtime()
        var segmentStartedAtMs = loopStartedAtMs
        var segmentChunks = 0
        var segmentSamples = 0L
        var segmentReadMs = 0L
        var segmentDecodeMs = 0L
        var segmentDecodeMaxMs = 0L
        var segmentEmitMs = 0L
        var segmentLastPartialAtMs = 0L
        var totalSamplesRead = 0L

        fun resetSegmentStats(now: Long) {
            segmentStartedAtMs = now
            segmentChunks = 0
            segmentSamples = 0L
            segmentReadMs = 0L
            segmentDecodeMs = 0L
            segmentDecodeMaxMs = 0L
            segmentEmitMs = 0L
            segmentLastPartialAtMs = 0L
        }

        fun captureDebug(samples: ShortArray, count: Int) {
            val enabled = debugSaveAudioProvider()
            if (enabled && debugRecorder == null) {
                debugRecorder = runCatching {
                    val outputDir = DebugAudioStore.directory(appContext)
                    DebugAudioRecorder(outputDir).also { recorder ->
                        val file = recorder.start()
                        Log.i("OpenAssistDebug", "Saving STT audio to ${file.absolutePath}")
                    }
                }.onFailure {
                    Log.w("OpenAssistDebug", "Could not start debug audio capture", it)
                }.getOrNull()
            } else if (!enabled && debugRecorder != null) {
                runCatching { debugRecorder?.close() }
                debugRecorder = null
            }
            if (enabled) {
                debugRecorder?.let { recorder ->
                    runCatching { recorder.append(samples, count) }.onFailure {
                        Log.w("OpenAssistDebug", "Could not write debug audio", it)
                        runCatching { recorder.close() }
                        debugRecorder = null
                    }
                }
            }
        }

        fun addUtteranceAudio(samples: ShortArray, count: Int) {
            if (utteranceSamples >= maxUtteranceSamples) return
            val take = minOf(count, samples.size, maxUtteranceSamples - utteranceSamples)
            if (take <= 0) return
            utteranceChunks.add(samples.copyOf(take))
            utteranceSamples += take
        }

        fun drainUtteranceAudio(): ShortArray {
            if (utteranceSamples <= 0) return ShortArray(0)
            val out = ShortArray(utteranceSamples)
            var pos = 0
            for (chunk in utteranceChunks) {
                System.arraycopy(chunk, 0, out, pos, chunk.size)
                pos += chunk.size
            }
            utteranceChunks.clear()
            utteranceSamples = 0
            return out
        }

        fun clearUtteranceAudio() {
            utteranceChunks.clear()
            utteranceSamples = 0
        }

        suspend fun processChunk(
            chunk: ShortArray,
            count: Int,
            emitEvent: suspend (TranscriptEvent) -> Unit
        ) {
            if (count <= 0 || cancelled.get()) return
            val decodeStart = SystemClock.elapsedRealtime()
            val floats = FloatArray(count) { chunk[it] / 32768.0f }
            stream.acceptWaveform(floats, sampleRate)
            while (recognizer.isReady(stream)) {
                recognizer.decode(stream)
            }
            val decodeMs = SystemClock.elapsedRealtime() - decodeStart
            segmentDecodeMs += decodeMs
            if (decodeMs > segmentDecodeMaxMs) segmentDecodeMaxMs = decodeMs
            segmentChunks++
            segmentSamples += count
            totalSamplesRead += count
            addUtteranceAudio(chunk, count)
            val text = recognizer.getResult(stream).text.trim()
            if (text.isNotEmpty() && text != lastPartialText) {
                lastPartialText = text
                val emitStart = SystemClock.elapsedRealtime()
                emitEvent(TranscriptEvent.Partial(text))
                val now = SystemClock.elapsedRealtime()
                segmentEmitMs += now - emitStart
                segmentLastPartialAtMs = now
            }
            if (recognizer.isEndpoint(stream)) {
                val endpointAtMs = SystemClock.elapsedRealtime()
                val finalText = recognizer.getResult(stream).text.trim()
                val hadPartial = lastPartialText.isNotEmpty()
                recognizer.reset(stream)
                lastPartialText = ""
                if (finalText.isNotEmpty()) {
                    val pcm = drainUtteranceAudio()
                    val gateActive = SpeakerGate.isRequired || SpeakerGate.isActive
                    val speakerStart = SystemClock.elapsedRealtime()
                    val accepted = if (gateActive) {
                        SpeakerGate.acceptsPcm16(appContext, pcm).also { ok ->
                            if (!ok) Log.d("XAsrStt", "Ignored line from a non-wake speaker")
                        }
                    } else {
                        true
                    }
                    val speakerMs = if (gateActive) SystemClock.elapsedRealtime() - speakerStart else 0L
                    if (accepted) {
                        val emitStart = SystemClock.elapsedRealtime()
                        emitEvent(TranscriptEvent.Result(finalText))
                        segmentEmitMs += SystemClock.elapsedRealtime() - emitStart
                    } else if (hadPartial) {
                        val emitStart = SystemClock.elapsedRealtime()
                        emitEvent(TranscriptEvent.Partial(""))
                        segmentEmitMs += SystemClock.elapsedRealtime() - emitStart
                    }
                    val finishedAtMs = SystemClock.elapsedRealtime()
                    val audioMs = segmentSamples * 1000L / sampleRate
                    val wallMs = finishedAtMs - segmentStartedAtMs
                    val backlogMs = (finishedAtMs - loopStartedAtMs) -
                        totalSamplesRead * 1000L / sampleRate
                    val lastPartialToEndpointMs = if (segmentLastPartialAtMs > 0L) {
                        endpointAtMs - segmentLastPartialAtMs
                    } else {
                        -1L
                    }
                    val decodeAvg = if (segmentChunks > 0) segmentDecodeMs / segmentChunks else 0L
                    Log.i(
                        latencyTag,
                        "stt_line textLen=${finalText.length} audioMs=$audioMs wallMs=$wallMs " +
                            "backlogMs=$backlogMs chunks=$segmentChunks decodeMs=$segmentDecodeMs " +
                            "decodeAvgMs=$decodeAvg decodeMaxMs=$segmentDecodeMaxMs " +
                            "readMs=$segmentReadMs emitMs=$segmentEmitMs " +
                            "lastPartialToEndpointMs=$lastPartialToEndpointMs " +
                            "speakerGate=$gateActive speakerMs=$speakerMs accepted=$accepted " +
                            "resultAt=$finishedAtMs"
                    )
                    resetSegmentStats(finishedAtMs)
                } else {
                    drainUtteranceAudio()
                    if (hadPartial) {
                        val emitStart = SystemClock.elapsedRealtime()
                        emitEvent(TranscriptEvent.Partial(""))
                        segmentEmitMs += SystemClock.elapsedRealtime() - emitStart
                    }
                    resetSegmentStats(SystemClock.elapsedRealtime())
                }
            }
        }

        try {
            val initialSource = desiredSource(lastSpeakingAtMs)
            holder = openRecorder(initialSource)
            if (holder == null) {
                emit(TranscriptEvent.Error("Microphone is unavailable for offline speech recognition"))
                return@flow
            }
            currentSource = initialSource
            recorder = holder.record
            val buffer = ShortArray(1600)
            holder.record.startRecording()
            if (holder.record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                emit(TranscriptEvent.Error("Could not start microphone capture"))
                return@flow
            }
            var offset = 0
            while (offset < handoffSamples.size && !cancelled.get()) {
                val count = minOf(buffer.size, handoffSamples.size - offset)
                val chunk = ShortArray(count)
                System.arraycopy(handoffSamples, offset, chunk, 0, count)
                captureDebug(chunk, count)
                processChunk(chunk, count) { emit(it) }
                offset += count
            }
            while (!cancelled.get()) {
                if (assistantSpeakingProvider()) lastSpeakingAtMs = SystemClock.elapsedRealtime()
                val desired = desiredSource(lastSpeakingAtMs)
                if (desired != currentSource) {
                    val old = holder
                    recorder = null
                    runCatching { old?.record?.stop() }
                    old?.effects?.release()
                    runCatching { old?.record?.release() }
                    val replacement = openRecorder(desired)
                    if (replacement == null) {
                        emit(TranscriptEvent.Error("Microphone is unavailable for offline speech recognition"))
                        break
                    }
                    holder = replacement
                    currentSource = desired
                    recorder = replacement.record
                    replacement.record.startRecording()
                    if (replacement.record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        emit(TranscriptEvent.Error("Could not start microphone capture"))
                        break
                    }
                }
                val active = holder ?: break
                val readStart = SystemClock.elapsedRealtime()
                val read = active.record.read(buffer, 0, buffer.size)
                val readMs = SystemClock.elapsedRealtime() - readStart
                if (read <= 0) {
                    if (cancelled.get()) break
                    if (read == 0) {
                        kotlinx.coroutines.delay(10)
                        continue
                    }
                    val message = when (read) {
                        AudioRecord.ERROR_DEAD_OBJECT -> "Microphone disconnected (dead audio device)"
                        AudioRecord.ERROR_INVALID_OPERATION -> "Microphone read failed (invalid operation)"
                        AudioRecord.ERROR_BAD_VALUE -> "Microphone read failed (bad value)"
                        else -> "Microphone read failed ($read)"
                    }
                    emit(TranscriptEvent.Error(message))
                    break
                }
                segmentReadMs += readMs
                val chunk = ShortArray(read)
                System.arraycopy(buffer, 0, chunk, 0, read)
                captureDebug(chunk, read)
                processChunk(chunk, read) { emit(it) }
            }
        } catch (e: Exception) {
            if (!cancelled.get()) {
                emit(TranscriptEvent.Error(e.message ?: "Offline speech recognition failed"))
            }
        } finally {
            runCatching { debugRecorder?.close() }
            debugRecorder = null
            recorder = null
            holder?.let { active ->
                runCatching { active.record.stop() }
                runCatching { active.record.release() }
                active.effects.release()
            }
            runCatching { stream.release() }
        }
    }.flowOn(Dispatchers.IO)

    override fun stop() {
        cancel()
    }

    override fun cancel() {
        cancelled.set(true)
        runCatching { recorder?.stop() }
    }

    private data class RecorderHolder(
        val record: AudioRecord,
        val effects: AudioCaptureEffects,
        val source: Int
    )

    private fun desiredSource(lastSpeakingAtMs: Long): Int {
        val holdingEchoTail =
            lastSpeakingAtMs > 0L && SystemClock.elapsedRealtime() - lastSpeakingAtMs < 500L
        return if (assistantSpeakingProvider() || holdingEchoTail) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        }
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(source: Int): RecorderHolder? {
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val record = try {
            AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuffer, 32_000))
                .build()
        } catch (_: Exception) {
            return null
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        val inputKey = inputDeviceKeyProvider()
        if (!inputKey.isNullOrBlank()) {
            AudioDevices.resolveInput(appContext, inputKey)?.let { device ->
                runCatching { record.setPreferredDevice(device) }
            }
        }
        val effects = AudioCaptureEffects.enable(record.audioSessionId)
        return RecorderHolder(record, effects, source)
    }
}
