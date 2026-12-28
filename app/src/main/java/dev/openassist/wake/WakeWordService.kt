package dev.openassist.wake

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.openassist.AssistActivity
import dev.openassist.MainActivity
import dev.openassist.OpenAssistApp
import dev.openassist.R
import dev.openassist.core.data.OpenAssistRepository
import dev.openassist.core.voice.AudioDevices
import dev.openassist.core.voice.PreRollBuffer
import dev.openassist.core.wake.WakeSpeechGate
import dev.openassist.core.wake.WakeWordTuning
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import dev.openassist.voice.SpeakerAnchorHandoff
import dev.openassist.voice.WakeAudioHandoff
import dev.openassist.voice.XAsrEngine
import dev.openassist.voice.XAsrModelStore
import dev.openassist.voice.XAsrModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Shared in-process state so wake listening pauses during a conversation. */
object WakeWordRuntime {
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    @Volatile
    var conversationActive: Boolean = false
        set(value) {
            field = value
            refreshPaused()
        }

    /** True while AssistActivity is actually resumed in the foreground. */
    @Volatile
    var assistantVisible: Boolean = false

    /** True while Settings, MCP/Skills, or onboarding pages are open. */
    @Volatile
    var foregroundPageBlocked: Boolean = false
        set(value) {
            field = value
            refreshPaused()
        }

    @Synchronized
    private fun refreshPaused() {
        _paused.value = conversationActive || foregroundPageBlocked
    }
}

/**
 * Foreground microphone service that continuously listens for the enrolled
 * wake phrase. Detection launches [AssistActivity] in a fresh conversation.
 */
class WakeWordService : Service() {
    companion object {
        const val ACTION_STOP = "dev.openassist.action.STOP_WAKE_WORD"
        const val ACTION_RESUME = "dev.openassist.action.RESUME_WAKE_WORD"
        private const val CHANNEL_ID = "openassist_wake_word"
        private const val TRIGGER_CHANNEL_ID = "openassist_wake_trigger"
        private const val NOTIFICATION_ID = 4101
        private const val TRIGGER_NOTIFICATION_ID = 4102
        private const val RESUME_NOTIFICATION_ID = 4103
        private const val SAMPLE_RATE = 16_000
        private const val PRE_ROLL_MAX_SAMPLES = SAMPLE_RATE * 2
        private const val KWS_PRE_ROLL_MAX_SAMPLES = SAMPLE_RATE / 2
        private const val WAKE_ANCHOR_MS = 1_600
        private const val ASSISTANT_LAUNCH_TIMEOUT_MS = 2_500L

        fun start(context: Context): Boolean {
            val intent = Intent(context, WakeWordService::class.java)
            return try {
                ContextCompat.startForegroundService(context, intent)
                cancelResumeNotification(context)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun postResumeNotification(context: Context, phrase: String? = null) {
            ensureChannels(context)
            val resumeIntent = PendingIntent.getForegroundService(
                context,
                4,
                Intent(context, WakeWordService::class.java)
                    .setAction(ACTION_RESUME),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("OpenAssist wake word paused")
                .setContentText(
                    if (phrase.isNullOrBlank()) {
                        "Tap to resume wake-word listening"
                    } else {
                        "Tap to resume listening for \"$phrase\" after reboot"
                    }
                )
                .setContentIntent(resumeIntent)
                .setAutoCancel(true)
                .setSilent(true)
                .addAction(0, "Resume", resumeIntent)
                .build()
            try {
                context.getSystemService(NotificationManager::class.java)
                    .notify(RESUME_NOTIFICATION_ID, notification)
            } catch (_: Exception) {
            }
        }

        private fun cancelResumeNotification(context: Context) {
            try {
                context.getSystemService(NotificationManager::class.java)
                    .cancel(RESUME_NOTIFICATION_ID)
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, WakeWordService::class.java))
            } catch (_: Exception) {
            }
            clearTriggerNotification(context)
        }

        fun clearTriggerNotification(context: Context) {
            try {
                context.getSystemService(NotificationManager::class.java)
                    .cancel(TRIGGER_NOTIFICATION_ID)
            } catch (_: Exception) {
            }
        }

        /** Starts or stops the listener based on current settings and permission. */
        suspend fun sync(context: Context, repo: OpenAssistRepository) {
            val enabled = repo.settings.wakeWordEnabled.first()
            val words = repo.settings.wakeWords.first()
            val hasPhrase = words.any { it.phrase.isNotBlank() }
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (enabled && hasPhrase && granted) start(context) else stop(context)
        }

        private fun ensureChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Wake word listener",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps OpenAssist listening for the wake phrase."
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)

            val triggerChannel = NotificationChannel(
                TRIGGER_CHANNEL_ID,
                "Wake word launch",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Opens OpenAssist over the lock screen when the wake phrase is detected."
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(triggerChannel)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var detectionJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_RESUME) {
            cancelResumeNotification(this)
        }
        if (intent?.action == ACTION_STOP) {
            detectionJob?.cancel()
            scope.launch {
                runCatching {
                    (application as OpenAssistApp).repo.settings.setWakeWordEnabled(false)
                }
                stopSelf()
            }
            return START_NOT_STICKY
        }
        val notification = buildNotification("Listening for wake word…")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            // Background microphone FGS start can be blocked on newer Android.
            stopSelf()
            postResumeNotification(this)
            return START_NOT_STICKY
        }
        startDetection()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        detectionJob?.cancel()
        detectionJob = null
        WakeAudioHandoff.clear()
        SpeakerAnchorHandoff.clear()
        scope.cancel()
        super.onDestroy()
    }

    private fun startDetection() {
        detectionJob?.cancel()
        detectionJob = scope.launch { detectLoop() }
    }

    private suspend fun detectLoop() {
        runCatching {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        }
        val repo = (application as OpenAssistApp).repo
        if (!repo.settings.wakeWordEnabled.first()) {
            stopSelf()
            return
        }
        val words = repo.settings.wakeWords.first()
        val phraseSpecs = words
            .mapNotNull { word ->
                val phrase = word.phrase.trim()
                if (phrase.isBlank()) null else phrase to word.threshold
            }
            .distinctBy { it.first }
        if (phraseSpecs.isEmpty()) {
            stopSelf()
            return
        }
        val sensitivity = repo.settings.wakeWordSensitivity.first()
        val phraseLabel = phraseSpecs.joinToString(" / ") { it.first }
        updateNotification(phraseLabel)

        val modelDir = try {
            KwsModelStore.ensureModel(applicationContext)
        } catch (e: Exception) {
            android.util.Log.e("WakeWordService", "KWS model unavailable", e)
            stopSelf()
            return
        }
        val tokenizer = KwsTokenizer(File(modelDir, KwsModelStore.TOKENS))
        val encodedKeywords = phraseSpecs.mapNotNull { (phrase, calibratedThreshold) ->
            val threshold = WakeWordTuning.effectiveThreshold(calibratedThreshold, sensitivity)
            tokenizer.encode(phrase)?.also { encoded ->
                val source = if (calibratedThreshold != null) "calibrated" else "default"
                android.util.Log.i(
                    "WakeWordService",
                    "KWS keyword: $phrase -> $encoded #$threshold ($source)"
                )
            }?.let { encoded -> WakeWordTuning.keywordLine(encoded, threshold) }
        }
        if (encodedKeywords.isEmpty()) {
            android.util.Log.e("WakeWordService", "No wake phrases could be encoded for KWS")
            stopSelf()
            return
        }
        val keywordsFile = KwsModelStore.writeKeywords(applicationContext, encodedKeywords)
        val threshold = WakeWordTuning.thresholdForSensitivity(sensitivity)
        android.util.Log.i(
            "WakeWordService",
            "KWS sensitivity=$sensitivity defaultThreshold=$threshold score=${WakeWordTuning.KEYWORDS_SCORE} phrases=$phraseLabel"
        )
        val spotter = try {
            KeywordSpotter(
                config = KeywordSpotterConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = File(modelDir, KwsModelStore.ENCODER).absolutePath,
                            decoder = File(modelDir, KwsModelStore.DECODER).absolutePath,
                            joiner = File(modelDir, KwsModelStore.JOINER).absolutePath
                        ),
                        tokens = File(modelDir, KwsModelStore.TOKENS).absolutePath,
                        numThreads = 1,
                        provider = "cpu",
                        modelType = "zipformer2"
                    ),
                    keywordsFile = keywordsFile.absolutePath,
                    keywordsScore = WakeWordTuning.KEYWORDS_SCORE,
                    keywordsThreshold = threshold,
                    numTrailingBlanks = 2
                )
            )
        } catch (e: Exception) {
            android.util.Log.e("WakeWordService", "Failed to initialize KWS", e)
            stopSelf()
            return
        }
        val stream = spotter.createStream()
        // Warm the X-ASR model as soon as the wake engine is up so the first
        // wake word can start recognizing immediately instead of paying the load
        // cost mid-utterance.
        scope.launch {
            runCatching {
                val id = repo.settings.speechModelId.first()
                val spec = XAsrModels.resolveForUse(applicationContext, id)
                if (XAsrModelStore.isReady(applicationContext, spec)) {
                    XAsrEngine.get(applicationContext, spec)
                    android.util.Log.i("WakeWordService", "X-ASR model ready: ${spec.id}")
                }
            }
        }
        val buffer = ShortArray(1600)
        val floatBuffer = FloatArray(buffer.size)
        var recorder: WakeRecorder? = null
        val preRoll = PreRollBuffer(PRE_ROLL_MAX_SAMPLES)
        val kwsPreRoll = PreRollBuffer(KWS_PRE_ROLL_MAX_SAMPLES)
        val speechGate = WakeSpeechGate()

        fun feedPcm(pcm: ShortArray, count: Int): Boolean {
            var offset = 0
            while (offset < count) {
                val n = minOf(floatBuffer.size, count - offset)
                for (i in 0 until n) {
                    floatBuffer[i] = pcm[offset + i] / 32768.0f
                }
                val samples = if (n == floatBuffer.size) floatBuffer else floatBuffer.copyOf(n)
                stream.acceptWaveform(samples, SAMPLE_RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val result = spotter.getResult(stream)
                    if (result.keyword.isNotBlank()) return true
                }
                offset += n
            }
            return false
        }

        fun resetGate() {
            speechGate.reset()
            kwsPreRoll.clear()
        }

        try {
            while (currentCoroutineContext().isActive) {
                if (WakeWordRuntime.paused.value) {
                    recorder = releaseRecorder(recorder)
                    spotter.reset(stream)
                    preRoll.clear()
                    resetGate()
                    WakeWordRuntime.paused.first { !it }
                    continue
                }
                if (recorder == null) {
                    val inputDeviceKey = repo.settings.audioInputDevice.first()
                    recorder = createRecorder(inputDeviceKey)
                    if (recorder == null) {
                        delay(400)
                        continue
                    }
                    spotter.reset(stream)
                    resetGate()
                }
                val read = try {
                    recorder.record.read(buffer, 0, buffer.size)
                } catch (_: Exception) {
                    -1
                }
                if (read <= 0) {
                    recorder = releaseRecorder(recorder)
                    spotter.reset(stream)
                    preRoll.clear()
                    resetGate()
                    delay(200)
                    continue
                }
                preRoll.append(buffer, read)
                var matched = false
                when (speechGate.onChunk(buffer, read, SystemClock.elapsedRealtime())) {
                    WakeSpeechGate.Action.SILENCE -> kwsPreRoll.append(buffer, read)
                    WakeSpeechGate.Action.SPEECH_START -> {
                        kwsPreRoll.append(buffer, read)
                        val pending = kwsPreRoll.takeLast(KWS_PRE_ROLL_MAX_SAMPLES)
                        kwsPreRoll.clear()
                        if (pending.isNotEmpty()) matched = feedPcm(pending, pending.size)
                    }
                    WakeSpeechGate.Action.SPEECH -> {
                        matched = feedPcm(buffer, read)
                    }
                    WakeSpeechGate.Action.SPEECH_END -> {
                        spotter.reset(stream)
                        kwsPreRoll.clear()
                        kwsPreRoll.append(buffer, read)
                    }
                }
                if (matched) {
                    spotter.reset(stream)
                    resetGate()
                    val wakeAnchor = preRoll.takeLast(SAMPLE_RATE * WAKE_ANCHOR_MS / 1000)
                    if (wakeAnchor.isNotEmpty()) SpeakerAnchorHandoff.set(wakeAnchor)
                    preRoll.clear()
                    WakeWordRuntime.conversationActive = true
                    // Only hand off audio captured *after* detection; feeding the
                    // wake phrase itself to the recognizer made it show up as a user turn.
                    WakeAudioHandoff.begin(emptyList())
                    launchAssistant()
                    try {
                        captureWakeHandoff(recorder)
                    } finally {
                        recorder = releaseRecorder(recorder)
                        WakeAudioHandoff.producerFinished()
                    }
                    spotter.reset(stream)
                }
            }
        } finally {
            releaseRecorder(recorder)
            runCatching { stream.release() }
            runCatching { spotter.release() }
            WakeAudioHandoff.producerFinished()
        }
    }

    private suspend fun captureWakeHandoff(recorder: WakeRecorder?) {
        if (recorder == null) return
        val chunk = ShortArray(1600)
        // Keep capturing through a cold X-ASR model load so the beginning of the
        // request is not dropped before the recognizer claims the handoff.
        val deadline = SystemClock.elapsedRealtime() + 4_000L
        while (currentCoroutineContext().isActive &&
            WakeWordRuntime.conversationActive &&
            !WakeAudioHandoff.isClaimed() &&
            SystemClock.elapsedRealtime() < deadline
        ) {
            val read = try {
                recorder.record.read(chunk, 0, chunk.size)
            } catch (_: Exception) {
                -1
            }
            if (read <= 0) break
            WakeAudioHandoff.append(chunk, read)
        }
    }

    private data class WakeRecorder(
        val record: AudioRecord
    )

    private fun createRecorder(inputDeviceKey: String?): WakeRecorder? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) return null
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, SAMPLE_RATE / 2)
            )
        } catch (_: Exception) {
            return null
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }
        if (!inputDeviceKey.isNullOrBlank()) {
            AudioDevices.resolveInput(this, inputDeviceKey)?.let { device ->
                runCatching { recorder.setPreferredDevice(device) }
            }
        }
        return try {
            recorder.startRecording()
            WakeRecorder(recorder)
        } catch (_: Exception) {
            recorder.release()
            null
        }
    }

    private fun releaseRecorder(recorder: WakeRecorder?): WakeRecorder? {
        if (recorder == null) return null
        try {
            recorder.record.stop()
            recorder.record.release()
        } catch (_: Exception) {
            try {
                recorder.record.release()
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun launchAssistant() {
        // If the activity never becomes visible (background-start restriction,
        // missing notification/overlay permission, etc.), unpause the listener
        // instead of leaving the wake service stuck forever.
        scope.launch {
            delay(ASSISTANT_LAUNCH_TIMEOUT_MS)
            if (!WakeWordRuntime.assistantVisible) {
                WakeWordRuntime.conversationActive = false
            }
        }
        val intent = AssistActivity.internalWakeIntent(this)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val keyguard = getSystemService(KeyguardManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        val lockedOrScreenOff = keyguard?.isDeviceLocked == true || power?.isInteractive == false
        val manager = getSystemService(NotificationManager::class.java)
        val notificationsEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        val canFullScreen = notificationsEnabled &&
            (Build.VERSION.SDK_INT < 34 || manager.canUseFullScreenIntent())
        if (lockedOrScreenOff) {
            // SYSTEM_ALERT_WINDOW allows a background activity start on newer
            // Android, which is the most reliable way to open over the keyguard.
            if (Settings.canDrawOverlays(this)) {
                val launched = try {
                    startActivity(intent)
                    true
                } catch (_: Exception) {
                    false
                }
                if (launched) {
                    scope.launch {
                        delay(500)
                        if (!WakeWordRuntime.assistantVisible) {
                            if (canFullScreen) {
                                showLockScreenTrigger(intent, fullScreen = true)
                            } else if (notificationsEnabled) {
                                showLockScreenTrigger(intent, fullScreen = false)
                            }
                        }
                    }
                    return
                }
            }
            if (canFullScreen) {
                showLockScreenTrigger(intent, fullScreen = true)
                return
            }
            if (notificationsEnabled) {
                showLockScreenTrigger(intent, fullScreen = false)
            }
            if (!notificationsEnabled) {
                WakeWordRuntime.conversationActive = false
            }
            return
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            WakeWordRuntime.conversationActive = false
        }
    }

    private fun showLockScreenTrigger(activityIntent: Intent, fullScreen: Boolean) {
        val pending = PendingIntent.getActivity(
            this,
            2,
            activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, TRIGGER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("OpenAssist")
            .setContentText("Wake word detected")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setOngoing(false)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setTimeoutAfter(10_000L)
        if (fullScreen) {
            builder.setFullScreenIntent(pending, true)
        }
        getSystemService(NotificationManager::class.java)
            .notify(TRIGGER_NOTIFICATION_ID, builder.build())
    }

    private fun updateNotification(phrase: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            buildNotification("Listening for \"$phrase\"")
        )
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_SHOW_SETUP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("OpenAssist")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Stop", stopIntent)
            .build()
    }
}
