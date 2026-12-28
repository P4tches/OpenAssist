@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.openassist

import android.Manifest
import android.content.BroadcastReceiver
import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.WakeWordConfig
import dev.openassist.core.voice.VoiceSessionController
import dev.openassist.core.voice.VoiceSessionSnapshot
import dev.openassist.voice.XAsrStreamingTranscriber
import dev.openassist.voice.SpeakerAnchorHandoff
import dev.openassist.voice.SpeakerGate
import dev.openassist.voice.SpeakerVerifier
import dev.openassist.core.wake.WakeSessionPolicy
import dev.openassist.ui.ChatViewModel
import dev.openassist.ui.UiMessage
import dev.openassist.ui.home.HomeDisplayScreen
import dev.openassist.wake.WakeWordRuntime
import dev.openassist.wake.WakeWordService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AssistActivity : ComponentActivity() {
    companion object {
        const val EXTRA_THREAD_ID = "thread_id"
        const val EXTRA_RETURN_TO_SETTINGS_PANE = "return_to_settings_pane"
        const val EXTRA_RETURN_TO_MAIN = "return_to_main"
        const val ACTION_WAKE_WORD = "dev.openassist.action.WAKE_WORD"

        fun internalIntent(context: android.content.Context): Intent =
            InternalLaunchGuard.protect(context, Intent(context, AssistActivity::class.java))

        fun internalWakeIntent(context: android.content.Context): Intent =
            internalIntent(context).setAction(ACTION_WAKE_WORD)
    }

    private val viewModel: ChatViewModel by viewModels()
    private var returnToSettingsPane: String? = null
    private var returnBackCallback: OnBackPressedCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLockScreenLaunch()
        WakeWordService.clearTriggerNotification(applicationContext)
        val backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                val pane = returnToSettingsPane
                returnToSettingsPane = null
                isEnabled = false
                if (pane != null) {
                    startActivity(
                        Intent(this@AssistActivity, MainActivity::class.java)
                            .setAction(MainActivity.ACTION_SHOW_SETUP)
                            .putExtra(MainActivity.EXTRA_SETTINGS_PANE, pane)
                    )
                }
            }
        }
        returnBackCallback = backCallback
        onBackPressedDispatcher.addCallback(this, backCallback)
        if (savedInstanceState == null) handleIntent(intent)
        lifecycleScope.launch {
            WakeWordService.sync(applicationContext, viewModel.repo)
        }
        setContent {
            val themeMode by viewModel.repo.settings.themeMode.collectAsStateWithLifecycle(
                initialValue = SettingsRepository.THEME_MODE_AUTO
            )
            val dynamicColor by viewModel.repo.settings.dynamicColorEnabled
                .collectAsStateWithLifecycle(initialValue = true)
            OpenAssistTheme(themeMode, dynamicColor) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(openAssistBackgroundGradient())
                ) {
                    ChatScreen(viewModel = viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        enableLockScreenLaunch()
        WakeWordService.clearTriggerNotification(applicationContext)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        WakeWordRuntime.assistantVisible = true
        WakeWordService.clearTriggerNotification(applicationContext)
    }

    override fun onPause() {
        WakeWordRuntime.assistantVisible = false
        super.onPause()
    }

    override fun onStop() {
        WakeWordRuntime.conversationActive = false
        WakeWordRuntime.assistantVisible = false
        super.onStop()
    }

    override fun onDestroy() {
        WakeWordRuntime.conversationActive = false
        WakeWordRuntime.assistantVisible = false
        super.onDestroy()
    }

    private fun enableLockScreenLaunch() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun handleIntent(intent: Intent?) {
        val internal = InternalLaunchGuard.isInternal(this, intent)
        val threadId = if (internal) intent?.getStringExtra(EXTRA_THREAD_ID) else null
        returnToSettingsPane = if (internal) {
            intent?.getStringExtra(EXTRA_RETURN_TO_SETTINGS_PANE)
        } else {
            null
        }
        returnBackCallback?.isEnabled = returnToSettingsPane != null
        if (internal && intent?.getBooleanExtra(EXTRA_RETURN_TO_MAIN, false) == true) {
            // Returned from Settings: keep the current conversation as-is.
            returnToSettingsPane = null
            returnBackCallback?.isEnabled = false
            return
        }
        if (internal && intent?.action == ACTION_WAKE_WORD) {
            returnToSettingsPane = null
            viewModel.wakeWordActivated()
        } else if (!threadId.isNullOrBlank()) {
            viewModel.loadThread(threadId)
        } else {
            returnToSettingsPane = null
            lifecycleScope.launch {
                val isHomeDisplay =
                    viewModel.repo.settings.setupMode.first() == SettingsRepository.SETUP_MODE_HOME
                if (isHomeDisplay) {
                    viewModel.loadMostRecentThread()
                } else {
                    viewModel.newChat()
                }
            }
        }
    }
}

@Composable
private fun ChatScreen(viewModel: ChatViewModel) {
    val context = LocalContext.current
    val repo = viewModel.repo
    val profiles by repo.settings.profiles.collectAsStateWithLifecycle(initialValue = emptyList())
    val activeId by repo.settings.activeProfileId.collectAsStateWithLifecycle(initialValue = null)
    val wakeEnabled by repo.settings.wakeWordEnabled.collectAsStateWithLifecycle(initialValue = false)
    val wakePhrase by repo.settings.wakeWordPhrase.collectAsStateWithLifecycle(initialValue = "Hey Assistant")
    val wakeWords by repo.settings.wakeWords.collectAsStateWithLifecycle(initialValue = emptyList())
    val followUpListenSeconds by repo.settings.followUpListenSeconds.collectAsStateWithLifecycle(
        initialValue = SettingsRepository.DEFAULT_FOLLOW_UP_LISTEN_SECONDS
    )
    val continueWindowSeconds by repo.settings.wakeContinueWindowSeconds
        .collectAsStateWithLifecycle(
            initialValue = SettingsRepository.DEFAULT_WAKE_CONTINUE_WINDOW_SECONDS
        )
    val audioInputDevice by repo.settings.audioInputDevice.collectAsStateWithLifecycle(initialValue = null)
    val bargeInEnabled by repo.settings.bargeInEnabled.collectAsStateWithLifecycle(initialValue = true)
    val autoFollowUpEnabled by repo.settings.autoFollowUpEnabled.collectAsStateWithLifecycle(initialValue = true)
    val speechModelId by repo.settings.speechModelId.collectAsStateWithLifecycle(
        initialValue = SettingsRepository.DEFAULT_SPEECH_MODEL_ID
    )
    val debugSaveAudio by repo.settings.debugSaveAudio.collectAsStateWithLifecycle(
        initialValue = false
    )
    val setupMode by repo.settings.setupMode.collectAsStateWithLifecycle(initialValue = null)
    val isHomeMode = setupMode == SettingsRepository.SETUP_MODE_HOME
    val activeProfile: ProviderConfig? =
        profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()

    var listenRequest by remember { mutableStateOf(0) }
    var continuous by remember { mutableStateOf(false) }
    var silenceCount by remember { mutableStateOf(0) }
    var sessionTurns by remember { mutableStateOf(0) }
    var sessionNotice by remember { mutableStateOf<String?>(null) }
    var followUpDeadlineMs by remember { mutableStateOf<Long?>(null) }
    var mainViewResetNonce by remember { mutableStateOf(0) }
    var textInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val sessionRef = remember { arrayOfNulls<VoiceSessionController>(1) }

    val currentWakePhrases by rememberUpdatedState(
        wakeWords.map { it.phrase }.filter { it.isNotBlank() }
    )
    val currentActiveProfile by rememberUpdatedState(activeProfile)
    val currentAudioInputDevice by rememberUpdatedState(audioInputDevice)
    val currentTtsSpeaking by rememberUpdatedState(viewModel.ttsSpeaking)
    val currentBargeInEnabled by rememberUpdatedState(bargeInEnabled)
    val currentAutoFollowUpEnabled by rememberUpdatedState(autoFollowUpEnabled)
    val currentSpeechModelId by rememberUpdatedState(speechModelId)
    val currentDebugSaveAudio by rememberUpdatedState(debugSaveAudio)

    fun session(): VoiceSessionController? = sessionRef[0]

    fun stopVoice() {
        continuous = false
        silenceCount = 0
        followUpDeadlineMs = null
        sessionNotice = null
        session()?.cancelListening()
    }

    fun stopAllAudibleWork(notice: String? = "Stopped.") {
        viewModel.stop()
        continuous = false
        silenceCount = 0
        followUpDeadlineMs = null
        sessionNotice = notice
        SpeakerGate.clear()
        SpeakerAnchorHandoff.clear()
        session()?.stopSession()
    }

    val sessionListener = remember {
        object : VoiceSessionController.Listener {
            override fun onInterrupt(partial: String) {
                // Barge-in or wake-phrase interruption: stop the assistant now
                // while the controller keeps capturing the same utterance.
                viewModel.stop()
                continuous = true
                silenceCount = 0
                followUpDeadlineMs = null
                sessionNotice = null
                viewModel.clearNoFollowUpExpected()
                WakeWordRuntime.conversationActive = true
            }

            override fun onUtterance(text: String) {
                Log.i("OpenAssistLatency", "utterance_submit at=${SystemClock.elapsedRealtime()} textLen=${text.length}")
                sessionTurns++
                sessionNotice = null
                silenceCount = 0
                followUpDeadlineMs = null
                viewModel.send(text, currentActiveProfile)
            }

            override fun onDismiss(text: String) {
                stopAllAudibleWork("Stopped.")
                GlobalStop.dismiss(context)
            }

            override fun onNoSpeech() {
                if (!continuous || viewModel.streaming || viewModel.ttsSpeaking) return
                val deadline = followUpDeadlineMs
                if (deadline != null) {
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        continuous = false
                        silenceCount = 0
                        followUpDeadlineMs = null
                        session()?.cancelListening()
                        sessionNotice = "Follow-up window ended — say the wake word or tap the mic."
                    }
                } else {
                    silenceCount++
                    val limit = if (sessionTurns > 0) 2 else 3
                    if (silenceCount >= limit) {
                        continuous = false
                        silenceCount = 0
                        session()?.cancelListening()
                        sessionNotice = if (sessionTurns > 0) {
                            "Conversation ended — say the wake word or tap the mic."
                        } else {
                            "No speech heard — tap the mic to try again."
                        }
                    }
                }
            }

            override fun onError(message: String) {
                continuous = false
                followUpDeadlineMs = null
                session()?.stopSession()
                viewModel.error = message
            }
        }
    }

    val voiceSession = remember {
        VoiceSessionController(
            scope = scope,
            createTranscriber = {
                XAsrStreamingTranscriber(
                    context = context,
                    inputDeviceKeyProvider = { currentAudioInputDevice },
                    modelIdProvider = { currentSpeechModelId },
                    assistantSpeakingProvider = { currentTtsSpeaking },
                    debugSaveAudioProvider = { currentDebugSaveAudio }
                )
            },
            wakePhrases = { currentWakePhrases },
            ttsEchoText = { viewModel.echoReferenceText() },
            bargeInEnabled = { currentBargeInEnabled },
            autoFollowUpEnabled = { currentAutoFollowUpEnabled },
            requireVerifiedSpeech = { SpeakerGate.isActive || SpeakerGate.isRequired },
            listener = sessionListener
        ).also { sessionRef[0] = it }
    }
    val sessionSnapshot by voiceSession.snapshot.collectAsStateWithLifecycle(
        initialValue = VoiceSessionSnapshot()
    )
    val listening = sessionSnapshot.listening
    val partialText = sessionSnapshot.partialText

    LaunchedEffect(audioInputDevice) {
        voiceSession.restartCapture()
    }

    val assistLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(assistLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    stopVoice()
                    voiceSession.setCaptureSuspended(true)
                }
                Lifecycle.Event.ON_START -> voiceSession.setCaptureSuspended(false)
                else -> Unit
            }
        }
        assistLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { assistLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(continuous, listening, viewModel.streaming, viewModel.ttsSpeaking) {
        val active = continuous || listening || viewModel.streaming || viewModel.ttsSpeaking
        WakeWordRuntime.conversationActive = active
        voiceSession.setConversationActive(active)
        if (!active) {
            // Keep the speaker anchor through short gaps between streaming and
            // TTS so the assistant cannot re-anchor to or barge in on its own voice.
            delay(3_000)
            SpeakerGate.clear()
        }
    }

    LaunchedEffect(viewModel.streaming, viewModel.ttsSpeaking) {
        voiceSession.setAssistantState(viewModel.streaming, viewModel.ttsSpeaking)
    }

    DisposableEffect(Unit) {
        val stopReceiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: android.content.Context?, intent: Intent?) {
                if (intent?.action == GlobalStop.ACTION_STOP_ALL) {
                    stopAllAudibleWork("Stopped.")
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            stopReceiver,
            IntentFilter(GlobalStop.ACTION_STOP_ALL),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose {
            runCatching { context.unregisterReceiver(stopReceiver) }
            voiceSession.dispose()
        }
    }

    val activity = context as? Activity
    DisposableEffect(viewModel.streaming, listening, isHomeMode) {
        val keepOn = isHomeMode || viewModel.streaming || listening
        if (keepOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (keepOn) {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) listenRequest++
        else {
            continuous = false
            viewModel.error = "Microphone permission denied"
        }
    }

    fun talkAction() {
        if (session()?.current?.listening == true) {
            stopVoice()
        } else if (viewModel.streaming) {
            continuous = false
            followUpDeadlineMs = null
            sessionNotice = null
            viewModel.stop()
        } else if (profiles.isNotEmpty()) {
            SpeakerGate.clear()
            SpeakerAnchorHandoff.clear()
            viewModel.stopTts()
            viewModel.clearNoFollowUpExpected()
            continuous = true
            silenceCount = 0
            followUpDeadlineMs = null
            sessionNotice = null
            WakeWordRuntime.conversationActive = true
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) listenRequest++
            else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun sendTyped() {
        val text = textInput.trim()
        if (text.isEmpty() || viewModel.streaming || profiles.isEmpty()) return
        SpeakerGate.clear()
        SpeakerAnchorHandoff.clear()
        stopVoice()
        viewModel.stopTts()
        sessionNotice = null
        viewModel.send(text, activeProfile)
        textInput = ""
    }

    fun openSettings() {
        stopVoice()
        runCatching { (context as? Activity)?.stopLockTask() }
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_SHOW_SETUP)
        )
    }

    fun newChat() {
        stopVoice()
        SpeakerGate.clear()
        SpeakerAnchorHandoff.clear()
        sessionTurns = 0
        sessionNotice = null
        textInput = ""
        viewModel.newChat()
        if (isHomeMode) mainViewResetNonce++
    }

    LaunchedEffect(viewModel.voiceActivationCount, profiles.isNotEmpty()) {
        if (viewModel.voiceActivationCount > 0 && profiles.isNotEmpty()) {
            val activation = viewModel.voiceActivationCount
            val anchorPcm = SpeakerAnchorHandoff.claim()
            val focusEnabled = repo.settings.speakerFocusEnabled.first()
            // Clear any previous session's anchor before capture starts and mark
            // the gate as required immediately when speaker focus is enabled, so
            // speech captured while the anchor embedding is computing cannot
            // bypass verification.
            SpeakerGate.clear()
            SpeakerGate.setAnchor(null, required = focusEnabled)
            continuous = true
            silenceCount = 0
            followUpDeadlineMs = null
            sessionTurns = 0
            sessionNotice = null
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) listenRequest++
            else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            val embedding = if (focusEnabled && anchorPcm != null && anchorPcm.isNotEmpty()) {
                withContext(Dispatchers.Default) {
                    SpeakerVerifier.embedding(context, anchorPcm)
                }
            } else {
                null
            }
            if (continuous && viewModel.voiceActivationCount == activation) {
                if (focusEnabled && embedding == null) {
                    // Fail closed if speaker focus is enabled but the anchor could
                    // not be computed. Do not silently fall back to accepting all
                    // speakers.
                    SpeakerGate.setAnchor(null, required = true)
                    continuous = false
                    session()?.stopSession()
                    sessionNotice = "Speaker check unavailable — try the wake word again."
                } else {
                    SpeakerGate.setAnchor(embedding, required = focusEnabled)
                }
            }
        }
    }

    LaunchedEffect(listenRequest) {
        if (listenRequest > 0) {
            if (!continuous) return@LaunchedEffect
            voiceSession.beginListening()
        }
    }

    LaunchedEffect(
        viewModel.threadId,
        viewModel.threadActivityAtMs,
        continueWindowSeconds,
        continuous,
        listening,
        viewModel.streaming,
        viewModel.ttsSpeaking
    ) {
        val threadId = viewModel.threadId ?: return@LaunchedEffect
        if (continuous || listening || viewModel.streaming || viewModel.ttsSpeaking) {
            return@LaunchedEffect
        }
        val activityAt = viewModel.threadActivityAtMs ?: return@LaunchedEffect
        val windowMs = continueWindowSeconds * 1000L
        while (true) {
            val remaining = WakeSessionPolicy.remainingMs(
                activityAt,
                windowMs = windowMs
            ) ?: return@LaunchedEffect
            if (remaining <= 0L) break
            delay(remaining)
            if (viewModel.threadId != threadId) return@LaunchedEffect
        }
        // The continue-conversation window closed: clear the stale conversation
        // so the UI returns to its idle/main view.
        newChat()
    }

    LaunchedEffect(
        viewModel.streaming,
        viewModel.ttsSpeaking,
        viewModel.replyCount,
        viewModel.error,
        followUpListenSeconds,
        viewModel.noFollowUpExpected,
        autoFollowUpEnabled
    ) {
        if (viewModel.error != null) {
            continuous = false
            followUpDeadlineMs = null
            session()?.stopSession()
            return@LaunchedEffect
        }
        if (!viewModel.streaming && viewModel.replyCount > 0 &&
            continuous && profiles.isNotEmpty()
        ) {
            // Restart is event-driven: this effect re-runs when ttsSpeaking flips
            // false, so there is no polling loop. A short guard still lets the
            // TTS output tail clear before the mic re-arms.
            if (viewModel.ttsSpeaking) return@LaunchedEffect
            if (!autoFollowUpEnabled) {
                delay(150)
                if (!continuous) return@LaunchedEffect
                if (!viewModel.streaming && !viewModel.ttsSpeaking) {
                    continuous = false
                    followUpDeadlineMs = null
                    silenceCount = 0
                    sessionNotice = null
                }
                return@LaunchedEffect
            }
            if (viewModel.noFollowUpExpected) {
                continuous = false
                followUpDeadlineMs = null
                silenceCount = 0
                sessionNotice = null
                session()?.cancelListening()
                return@LaunchedEffect
            }
            delay(150)
            if (continuous && !viewModel.streaming && !viewModel.ttsSpeaking) {
                silenceCount = 0
                followUpDeadlineMs =
                    SystemClock.elapsedRealtime() + followUpListenSeconds * 1000L
                sessionNotice = null
                if (session()?.current?.listening == true) {
                    // Capture already rolled into listening; keep any partial speech.
                    voiceSession.armListeningTimer()
                } else {
                    listenRequest++
                }
            }
        }
    }

    LaunchedEffect(
        continuous,
        followUpDeadlineMs,
        listening,
        partialText.isNotBlank(),
        viewModel.streaming,
        viewModel.ttsSpeaking
    ) {
        val deadline = followUpDeadlineMs
        if (!continuous || deadline == null) return@LaunchedEffect
        val remaining = deadline - SystemClock.elapsedRealtime()
        if (remaining > 0) delay(remaining)
        if (!continuous || followUpDeadlineMs != deadline) return@LaunchedEffect
        if (viewModel.streaming || viewModel.ttsSpeaking) return@LaunchedEffect
        if (listening && partialText.isNotBlank()) {
            followUpDeadlineMs = SystemClock.elapsedRealtime() + 2_000L
            return@LaunchedEffect
        }
        continuous = false
        silenceCount = 0
        followUpDeadlineMs = null
        voiceSession.cancelListening()
        sessionNotice = "Follow-up window ended — say the wake word or tap the mic."
    }

    LaunchedEffect(viewModel.messages.size, viewModel.messages.lastOrNull()?.content?.length) {
        if (!isHomeMode && viewModel.messages.isNotEmpty()) {
            listState.animateScrollToItem(viewModel.messages.lastIndex)
        }
    }

    val statusText = when {
        listening -> "Listening…"
        viewModel.streaming && viewModel.toolCallCount > 0 -> "Running tools…"
        viewModel.streaming -> "Thinking…"
        viewModel.ttsSpeaking -> "Speaking…"
        continuous && viewModel.error == null -> "Listening for a follow-up…"
        else -> null
    }
    val visualState = when {
        listening -> AssistantVisualState.LISTENING
        viewModel.streaming -> AssistantVisualState.THINKING
        viewModel.ttsSpeaking -> AssistantVisualState.SPEAKING
        continuous && viewModel.error == null -> AssistantVisualState.LISTENING
        else -> AssistantVisualState.IDLE
    }
    val statusAccent = when (visualState) {
        AssistantVisualState.LISTENING -> MaterialTheme.colorScheme.primary
        AssistantVisualState.THINKING -> MaterialTheme.colorScheme.secondary
        AssistantVisualState.SPEAKING -> MaterialTheme.colorScheme.primary
        AssistantVisualState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusBackground = when (visualState) {
        AssistantVisualState.LISTENING -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        AssistantVisualState.THINKING -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
        AssistantVisualState.SPEAKING -> MaterialTheme.colorScheme.primaryContainer
        AssistantVisualState.IDLE -> MaterialTheme.colorScheme.surfaceVariant
    }
    if (isHomeMode) {
        val homeDisplayOled by repo.settings.homeDisplayOled.collectAsStateWithLifecycle(
            initialValue = false
        )
        val homeDisplayKiosk by repo.settings.homeDisplayKiosk.collectAsStateWithLifecycle(
            initialValue = false
        )
        val lastResponse = viewModel.messages
            .lastOrNull { it.role == "assistant" && it.content.isNotBlank() }
            ?.content
            .orEmpty()
        HomeDisplayScreen(
            lastResponse = lastResponse,
            hasProfiles = profiles.isNotEmpty(),
            listening = listening,
            streaming = viewModel.streaming,
            ttsSpeaking = viewModel.ttsSpeaking,
            partialText = partialText,
            statusText = statusText,
            error = viewModel.error,
            sessionNotice = sessionNotice,
            wakeEnabled = wakeEnabled,
            wakePhrase = wakeWords
                .map { it.phrase.trim() }
                .filter { it.isNotBlank() }
                .take(2)
                .joinToString("” / “")
                .ifBlank { wakePhrase },
            oledMode = homeDisplayOled,
            kioskMode = homeDisplayKiosk,
            mainViewResetNonce = mainViewResetNonce,
            onStopSpeaking = { viewModel.stopTts() },
            onOpenSettings = { openSettings() }
        )
        return
    }
    val isDarkTheme = LocalOpenAssistDarkTheme.current
    val listenMix by animateFloatAsState(
        targetValue = if (visualState == AssistantVisualState.LISTENING) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "listenBackgroundMix"
    )
    val thinkMix by animateFloatAsState(
        targetValue = if (visualState == AssistantVisualState.THINKING) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "thinkBackgroundMix"
    )
    val speakMix by animateFloatAsState(
        targetValue = if (visualState == AssistantVisualState.SPEAKING) 1f else 0f,
        animationSpec = tween(450),
        label = "speakingBackgroundMix"
    )
    val baseTop = if (isDarkTheme) Color(0xFF0E1020) else Color(0xFFF7F5FF)
    val baseBottom = if (isDarkTheme) Color(0xFF07070C) else Color(0xFFEEF2FB)
    val listenTop = if (isDarkTheme) {
        if (isHomeMode) Color(0xFF3A2375) else Color(0xFF2A1D55)
    } else {
        if (isHomeMode) Color(0xFFE0CEFF) else Color(0xFFECE2FF)
    }
    val listenBottom = if (isDarkTheme) {
        if (isHomeMode) Color(0xFF1A0E3A) else Color(0xFF140B2A)
    } else {
        if (isHomeMode) Color(0xFFF0E2FF) else Color(0xFFF5EEFF)
    }
    val thinkTop = if (isDarkTheme) Color(0xFF1A2A56) else Color(0xFFE4ECFF)
    val thinkBottom = if (isDarkTheme) Color(0xFF0D152E) else Color(0xFFEFF3FF)
    val speakTop = if (isDarkTheme) Color(0xFF3A1F4A) else Color(0xFFF6E4F5)
    val speakBottom = if (isDarkTheme) Color(0xFF1A0D24) else Color(0xFFFFF0FA)
    val backgroundTop = lerp(
        lerp(lerp(baseTop, listenTop, listenMix), thinkTop, thinkMix),
        speakTop,
        speakMix
    )
    val backgroundBottom = lerp(
        lerp(lerp(baseBottom, listenBottom, listenMix), thinkBottom, thinkMix),
        speakBottom,
        speakMix
    )
    val activeBackground = Brush.verticalGradient(listOf(backgroundTop, backgroundBottom))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(activeBackground)
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val headerMarkShape = MaterialShapes.Cookie9Sided.toShape()
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(headerMarkShape)
                    .background(GeminiGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "OpenAssist",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    activeProfile?.displayName ?: "No provider configured",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            IconButton(onClick = { newChat() }) {
                Icon(Icons.Filled.Add, contentDescription = "New chat", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(
                onClick = {
                    if (viewModel.ttsSpeaking) viewModel.stopTts()
                    viewModel.toggleVoice()
                }
            ) {
                Icon(
                    if (viewModel.voiceRepliesEnabled) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                    contentDescription = "Toggle voice replies",
                    tint = if (viewModel.voiceRepliesEnabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = {
                context.startActivity(Intent(context, McpActivity::class.java))
            }) {
                Icon(Icons.Filled.Extension, contentDescription = "MCP and skills", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { openSettings() }) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when {
                profiles.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            "Set up OpenAssist",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            "Add a provider profile to start chatting.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Button(onClick = { openSettings() }) { Text("Open Settings") }
                    }
                }
                viewModel.messages.isEmpty() -> {
                    val wakeLabel = wakeWords
                        .map { it.phrase.trim() }
                        .filter { it.isNotBlank() }
                        .take(2)
                        .joinToString("” / “")
                        .ifBlank { wakePhrase }
                    WelcomeState(wakeEnabled = wakeEnabled, wakePhrase = wakeLabel)
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        items(viewModel.messages, key = { it.id }) { message ->
                            val isLast = message.id == viewModel.messages.lastOrNull()?.id
                            MessageItem(
                                message = message,
                                isStreaming = isLast && viewModel.streaming
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
        ) {
            viewModel.error?.let { error ->
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            sessionNotice?.let { notice ->
                Text(
                    notice,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            if (listening && partialText.isNotBlank()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        "“$partialText”",
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3
                    )
                }
            }

            if (statusText != null || viewModel.ttsSpeaking) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (statusText != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(statusBackground)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PulsingDot(color = statusAccent)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                statusText,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = statusAccent
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (viewModel.ttsSpeaking) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { viewModel.stopTts() }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.VolumeOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "Stop speaking",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(30.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    modifier = Modifier.padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = textInput,
                        onValueChange = { textInput = it },
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 12.dp),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.secondary),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { sendTyped() }),
                        decorationBox = { innerTextField ->
                            Box {
                                if (textInput.isEmpty()) {
                                    Text(
                                        "Ask OpenAssist",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                innerTextField()
                            }
                        }
                    )
                    if (textInput.isNotBlank()) {
                        IconButton(
                            onClick = { sendTyped() },
                            enabled = profiles.isNotEmpty() && !viewModel.streaming
                        ) {
                            Icon(
                                Icons.Filled.Send,
                                contentDescription = "Send",
                                tint = if (profiles.isNotEmpty() && !viewModel.streaming) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    MicOrb(
                        listening = listening,
                        streaming = viewModel.streaming,
                        enabled = profiles.isNotEmpty(),
                        onClick = { talkAction() }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    AmbientActivationOverlay(
        state = visualState,
        homeMode = isHomeMode,
        modifier = Modifier.fillMaxSize()
    )
    }
}

private enum class AssistantVisualState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING
}

@Composable
private fun AmbientActivationOverlay(
    state: AssistantVisualState,
    homeMode: Boolean,
    modifier: Modifier = Modifier
) {
    if (state == AssistantVisualState.IDLE) return
    val transition = rememberInfiniteTransition(label = "ambientActivation")
    val pulse by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "ambientActivationPulse"
    )
    val glowColor = when (state) {
        AssistantVisualState.LISTENING -> MaterialTheme.colorScheme.primary
        AssistantVisualState.THINKING -> MaterialTheme.colorScheme.secondary
        AssistantVisualState.SPEAKING -> Color(0xFFB58AF7)
        AssistantVisualState.IDLE -> MaterialTheme.colorScheme.primary
    }
    val strength = if (homeMode) 1f else 0.72f
    Canvas(modifier = modifier) {
        val alpha = (pulse * strength).coerceIn(0f, 1f)
        val maxDim = maxOf(size.width, size.height)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.Transparent,
                    Color.Transparent,
                    glowColor.copy(alpha = 0.16f * alpha),
                    glowColor.copy(alpha = 0.42f * alpha)
                ),
                center = Offset(size.width / 2f, size.height / 2f),
                radius = maxDim * 0.72f
            )
        )
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    glowColor.copy(alpha = 0.65f * alpha),
                    glowColor.copy(alpha = 0.22f * alpha),
                    glowColor.copy(alpha = 0.65f * alpha)
                )
            ),
            style = Stroke(width = (if (homeMode) 8.dp else 5.dp).toPx())
        )
    }
}

@Composable
private fun WelcomeState(wakeEnabled: Boolean, wakePhrase: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val welcomeMarkShape = MaterialShapes.Cookie9Sided.toShape()
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(welcomeMarkShape)
                .background(GeminiGradient),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.AutoAwesome,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(34.dp)
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "Hi, how can I help?",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap the mic to talk. I'll keep listening for follow-ups.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (wakeEnabled) {
            Spacer(Modifier.height(16.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    "“$wakePhrase”",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

@Composable
private fun MessageItem(message: UiMessage, isStreaming: Boolean) {
    val isUser = message.role == "user"
    if (isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 340.dp)
            ) {
                Text(
                    text = message.content,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f).padding(top = 2.dp)) {
                if (message.content.isBlank() && isStreaming) {
                    LoadingIndicator(
                        modifier = Modifier.size(26.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Text(
                        text = message.content.ifEmpty { "…" },
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }
    }
}

@Composable
private fun PulsingDot(color: Color) {
    val transition = rememberInfiniteTransition(label = "status")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "statusAlpha"
    )
    Box(
        modifier = Modifier
            .size(7.dp)
            .alpha(alpha)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
private fun MicOrb(
    listening: Boolean,
    streaming: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "mic")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "micPulse"
    )
    val ringAlpha by transition.animateFloat(
        initialValue = 0.65f,
        targetValue = 0.15f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "micRing"
    )
    Box(
        modifier = Modifier.size(60.dp),
        contentAlignment = Alignment.Center
    ) {
        if (listening) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .scale(pulse)
                    .alpha(ringAlpha)
                    .clip(CircleShape)
                    .background(GeminiGradient)
            )
        }
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(
                    if (streaming) {
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.surfaceVariant,
                                MaterialTheme.colorScheme.outlineVariant
                            )
                        )
                    } else {
                        GeminiGradient
                    }
                )
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = when {
                    listening || streaming -> Icons.Filled.Stop
                    else -> Icons.Filled.Mic
                },
                contentDescription = when {
                    listening -> "Stop listening"
                    streaming -> "Stop response"
                    else -> "Talk"
                },
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
