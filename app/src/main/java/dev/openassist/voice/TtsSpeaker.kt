package dev.openassist.voice

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.voice.AudioDevices
import dev.openassist.core.voice.AudioRouting
import dev.openassist.core.voice.SpeechTextNormalizer
import dev.openassist.core.voice.SpeechTextSanitizer
import java.util.Locale

class TtsSpeaker(context: Context) {
    private val appContext = context.applicationContext
    private var pendingUtterances = 0
    private var lastReportedSpeaking = false
    private var selectedSystemVoice: String? = null
    private var selectedOnDeviceVoice: String? = null
    private var outputDeviceKey: String? = null
    private var appliedRouting = false
    @Volatile private var activeEngine = SettingsRepository.TTS_ENGINE_PIPER
    private var systemReady = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val utteranceTexts = linkedMapOf<String, String>()
    private val recentTexts = ArrayDeque<String>()
    private var utteranceSeq = 0L

    var onSpeakingChanged: ((Boolean) -> Unit)? = null
    var onReady: (() -> Unit)? = null
    var onEchoTextChanged: ((String) -> Unit)? = null

    private val onDevice = OnDeviceTtsBackend(appContext) { utteranceId, success ->
        handleOnDeviceFinished(utteranceId, success)
    }

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            synchronized(this@TtsSpeaker) {
                systemReady = true
                applyAudioAttributes()
                applyPreferredSystemVoice()
            }
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    handleSystemFinished(utteranceId, remember = true)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    handleSystemFinished(utteranceId, remember = false)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    handleSystemFinished(utteranceId, remember = false)
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    synchronized(this@TtsSpeaker) {
                        pendingUtterances = 0
                        utteranceTexts.clear()
                        notifyEchoChanged()
                        restoreRoutingIfIdle()
                        reportSpeaking()
                    }
                }
            })
            mainHandler.post { onReady?.invoke() }
        }
    }

    val isReady: Boolean
        get() = TtsModels.byEngine(activeEngine)?.let { spec ->
            TtsModelStore.isReady(appContext, spec)
        } ?: systemReady

    private fun activeSpec(): TtsModelSpec? = TtsModels.byEngine(activeEngine)

    fun isSpeaking(): Boolean =
        pendingUtterances > 0 || (systemReady && tts.isSpeaking) ||
            (activeSpec() != null && onDevice.isPlaying())

    fun selectEngine(engineName: String?) {
        val next = SettingsRepository.normalizeTtsEngine(engineName)
        val spec = TtsModels.byEngine(next)
        synchronized(this) {
            if (next == activeEngine) {
                if (spec != null && TtsModelStore.isReady(appContext, spec)) {
                    onDevice.preload(spec)
                }
                mainHandler.post { onReady?.invoke() }
                return
            }
            stop()
            activeEngine = next
            if (spec != null) {
                if (TtsModelStore.isReady(appContext, spec)) onDevice.preload(spec)
            } else if (systemReady) {
                applyPreferredSystemVoice()
            }
        }
        mainHandler.post { onReady?.invoke() }
    }

    /** Re-reads the active engine state (e.g. after a model download or delete). */
    fun refresh() {
        synchronized(this) {
            val spec = activeSpec()
            if (spec != null && TtsModelStore.isReady(appContext, spec)) {
                onDevice.preload(spec)
            }
        }
        mainHandler.post { onReady?.invoke() }
    }

    /** Selects a system TextToSpeech voice by name; null/blank uses the default. */
    fun selectSystemVoice(voiceName: String?) {
        synchronized(this) {
            selectedSystemVoice = voiceName?.takeIf { it.isNotBlank() }
            if (activeSpec() == null && systemReady) applyPreferredSystemVoice()
        }
        mainHandler.post { onReady?.invoke() }
    }

    /** Selects an on-device voice (formatted as "&lt;engine&gt;:&lt;speaker id&gt;"). */
    fun selectOnDeviceVoice(voiceName: String?) {
        synchronized(this) {
            selectedOnDeviceVoice = voiceName?.takeIf { it.isNotBlank() }
        }
        mainHandler.post { onReady?.invoke() }
    }

    /** Selects a saved output device key; null/blank uses the phone default. */
    fun selectOutputDevice(deviceKey: String?) {
        synchronized(this) {
            outputDeviceKey = deviceKey?.takeIf { it.isNotBlank() }
            onDevice.selectOutputDevice(outputDeviceKey)
            if (systemReady) applyAudioAttributes()
        }
    }

    fun voices(): List<TtsVoiceInfo> {
        val spec = activeSpec()
        if (spec != null) {
            return if (TtsModelStore.isReady(appContext, spec)) {
                spec.voiceOptions
            } else {
                emptyList()
            }
        }
        if (!systemReady) return emptyList()
        return try {
            tts.voices.orEmpty()
                .mapNotNull { voice ->
                    val locale = voice.locale ?: return@mapNotNull null
                    TtsVoiceInfo(
                        name = voice.name,
                        localeTag = locale.toLanguageTag(),
                        quality = voice.quality,
                        latency = voice.latency,
                        requiresNetwork = voice.isNetworkConnectionRequired
                    )
                }
                .sortedWith(
                    compareByDescending<TtsVoiceInfo> { it.quality }
                        .thenBy { it.requiresNetwork }
                        .thenBy { it.localeDisplay }
                        .thenBy { it.name }
                )
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun currentVoiceName(): String? = if (activeSpec() != null) {
        selectedOnDeviceVoice
    } else if (systemReady) {
        runCatching { tts.voice?.name }.getOrNull()
    } else {
        null
    }

    private fun applyAudioAttributes() {
        try {
            val usage = if (outputDeviceKey != null) {
                AudioAttributes.USAGE_VOICE_COMMUNICATION
            } else {
                AudioAttributes.USAGE_MEDIA
            }
            val attributes = AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            tts.setAudioAttributes(attributes)
        } catch (_: Exception) {
        }
    }

    private fun applyOutputRouting() {
        if (!outputDeviceKey.isNullOrBlank()) {
            val device = AudioDevices.resolveOutput(appContext, outputDeviceKey)
            if (device != null) {
                appliedRouting = AudioRouting.applyOutput(appContext, device)
            } else {
                AudioRouting.restore(appContext)
                appliedRouting = false
            }
        } else {
            AudioRouting.restore(appContext)
            appliedRouting = false
        }
    }

    private fun restoreRoutingIfIdle() {
        if (pendingUtterances == 0 && appliedRouting) {
            AudioRouting.restore(appContext)
            appliedRouting = false
        }
    }

    private fun applyPreferredSystemVoice() {
        val wanted = selectedSystemVoice
        if (wanted != null) {
            val voice = try {
                tts.voices.orEmpty().firstOrNull { it.name == wanted }
            } catch (_: Exception) {
                null
            }
            if (voice != null) {
                try {
                    if (tts.setVoice(voice) == TextToSpeech.SUCCESS) {
                        tts.setSpeechRate(1.0f)
                        return
                    }
                } catch (_: Exception) {
                }
            }
        }
        val result = tts.setLanguage(Locale.getDefault())
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.language = Locale.US
        }
        tts.setSpeechRate(1.0f)
    }

    private fun reportSpeaking() {
        val speaking = pendingUtterances > 0 ||
            (systemReady && activeSpec() == null && tts.isSpeaking) ||
            (activeSpec() != null && onDevice.isPlaying())
        if (speaking != lastReportedSpeaking) {
            lastReportedSpeaking = speaking
            onSpeakingChanged?.invoke(speaking)
        }
    }

    @Synchronized
    fun speak(text: String) {
        if (!isReady) return
        val sanitized = SpeechTextSanitizer.sanitize(text)
        if (sanitized.isBlank()) return
        val spec = activeSpec()
        val clean = if (spec != null) {
            SpeechTextNormalizer.normalize(sanitized)
        } else {
            sanitized
        }
        if (clean.isBlank()) return
        if (spec == null && !systemReady) return
        applyOutputRouting()
        val id = "openassist-${System.nanoTime()}-${utteranceSeq++}"
        utteranceTexts[id] = clean
        notifyEchoChanged()
        if (spec != null) {
            pendingUtterances++
            onDevice.speak(clean, id, spec, selectedOnDeviceVoice)
        } else {
            pendingUtterances++
            val result = tts.speak(clean, TextToSpeech.QUEUE_ADD, null, id)
            if (result != TextToSpeech.SUCCESS) {
                utteranceTexts.remove(id)
                pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
                restoreRoutingIfIdle()
                notifyEchoChanged()
            }
        }
        reportSpeaking()
    }

    /** Clears the reference text used to reject microphone echo of TTS. */
    @Synchronized
    fun resetEchoReference() {
        utteranceTexts.clear()
        recentTexts.clear()
        notifyEchoChanged()
    }

    @Synchronized
    fun stop() {
        pendingUtterances = 0
        if (systemReady) tts.stop()
        onDevice.stop()
        utteranceTexts.clear()
        notifyEchoChanged()
        if (appliedRouting) {
            AudioRouting.restore(appContext)
            appliedRouting = false
        }
        reportSpeaking()
    }

    @Synchronized
    fun shutdown() {
        systemReady = false
        pendingUtterances = 0
        utteranceTexts.clear()
        recentTexts.clear()
        if (appliedRouting) {
            AudioRouting.restore(appContext)
            appliedRouting = false
        }
        try {
            reportSpeaking()
            tts.stop()
            tts.shutdown()
        } catch (_: Exception) {
        }
        onDevice.shutdown()
    }

    private fun handleSystemFinished(utteranceId: String?, remember: Boolean) {
        synchronized(this) {
            val text = utteranceId?.let { utteranceTexts.remove(it) } ?: return
            rememberText(text, remember)
            pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
            restoreRoutingIfIdle()
            notifyEchoChanged()
            reportSpeaking()
        }
    }

    private fun handleOnDeviceFinished(utteranceId: String, success: Boolean) {
        synchronized(this) {
            if (activeSpec() == null) return
            val text = utteranceTexts.remove(utteranceId) ?: return
            rememberText(text, success)
            pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
            restoreRoutingIfIdle()
            notifyEchoChanged()
            reportSpeaking()
        }
    }

    private fun rememberText(text: String, remember: Boolean) {
        if (remember && text.isNotBlank()) {
            recentTexts.addLast(text)
            while (recentTexts.size > 16) recentTexts.removeFirst()
        }
    }

    /** Synchronous snapshot of recent/queued TTS text for echo rejection. */
    @Synchronized
    fun echoReferenceText(): String =
        (recentTexts.toList() + utteranceTexts.values.toList())
            .joinToString(" ")
            .trim()

    private fun notifyEchoChanged() {
        onEchoTextChanged?.invoke(echoReferenceText())
    }
}
