@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.openassist

import android.Manifest
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.WakeWordConfig
import dev.openassist.core.provider.ProviderPresets
import dev.openassist.core.voice.AudioDeviceChoice
import dev.openassist.core.voice.AudioDevices
import dev.openassist.core.wake.WakeWordDetector
import dev.openassist.core.wake.WakeWordRecorder
import dev.openassist.core.wake.WakeWordTuning
import dev.openassist.voice.AckChime
import dev.openassist.voice.DebugAudioStore
import dev.openassist.voice.OnDeviceTtsRuntime
import dev.openassist.voice.TtsModelDownloader
import dev.openassist.voice.TtsModelSpec
import dev.openassist.voice.TtsModelStore
import dev.openassist.voice.TtsModels
import dev.openassist.voice.TtsSpeaker
import dev.openassist.voice.TtsVoiceInfo
import dev.openassist.voice.XAsrModelDownloader
import dev.openassist.voice.XAsrModelSpec
import dev.openassist.voice.XAsrModelStore
import dev.openassist.voice.XAsrModels
import dev.openassist.wake.WakeWordRuntime
import dev.openassist.ui.AboutLicensesSection
import dev.openassist.ui.AppearanceCard
import dev.openassist.ui.InterfaceCard
import dev.openassist.ui.rememberAppVersion
import dev.openassist.ui.activeProfilesFirst
import dev.openassist.ui.ProfileEditorDialog
import dev.openassist.ui.ResetSettingButton
import dev.openassist.ui.VoicePickerDialog
import dev.openassist.ui.WakeWordCalibrationDialog
import dev.openassist.ui.VoiceRow
import dev.openassist.wake.WakeWordService
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_SHOW_SETUP = "dev.openassist.action.SHOW_SETUP"
        const val EXTRA_SETTINGS_PANE = "settings_pane"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val showSetup = intent?.action == ACTION_SHOW_SETUP
        val initialSettingsPane = intent?.getStringExtra(EXTRA_SETTINGS_PANE)
        val app = application as OpenAssistApp
        setContent {
            val themeMode by app.repo.settings.themeMode.collectAsStateWithLifecycle(
                initialValue = SettingsRepository.THEME_MODE_AUTO
            )
            val dynamicColor by app.repo.settings.dynamicColorEnabled.collectAsStateWithLifecycle(
                initialValue = true
            )
            OpenAssistTheme(themeMode, dynamicColor) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(openAssistBackgroundGradient())
                ) {
                    if (showSetup) {
                        SetupScreen(initialPaneName = initialSettingsPane)
                    } else {
                        LaunchRouter()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action != ACTION_SHOW_SETUP) {
            lifecycleScope.launch {
                val repo = (application as OpenAssistApp).repo
                val done = repo.settings.onboardingCompleted.first()
                startActivity(
                    Intent(
                        this@MainActivity,
                        if (done) AssistActivity::class.java else OnboardingActivity::class.java
                    )
                )
                finish()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        WakeWordRuntime.foregroundPageBlocked = true
    }

    override fun onPause() {
        WakeWordRuntime.foregroundPageBlocked = false
        super.onPause()
    }
}

@Composable
private fun LaunchRouter() {
    val context = LocalContext.current
    val app = context.applicationContext as OpenAssistApp
    val repo = app.repo
    val onboardingCompleted by repo.settings.onboardingCompleted.collectAsStateWithLifecycle(
        initialValue = null as Boolean?
    )

    LaunchedEffect(onboardingCompleted) {
        val destination = launchDestination(onboardingCompleted) ?: return@LaunchedEffect
        context.startActivity(
            Intent(
                context,
                if (destination == LaunchDestination.ASSISTANT) {
                    AssistActivity::class.java
                } else {
                    OnboardingActivity::class.java
                }
            )
        )
        (context as? ComponentActivity)?.finish()
    }
}

private fun restartOpenAssist(context: Context) {
    val intent = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_MAIN
        addCategory(Intent.CATEGORY_LAUNCHER)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
    context.startActivity(intent)
    (context as? android.app.Activity)?.finish()
}

private fun formatWindow(seconds: Int): String {
    val minutes = seconds / 60
    val remainder = seconds % 60
    return when {
        minutes > 0 && remainder > 0 -> "${minutes} min ${remainder} s"
        minutes > 0 -> "${minutes} min"
        else -> "${seconds} s"
    }
}

private fun openSettingsIntent(context: Context, action: String): Boolean = try {
    context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: Exception) {
    false
}

private enum class SettingsPane(val title: String) {
    DISPLAY("Display & appearance"),
    PROVIDERS("Models & providers"),
    VOICE_WAKE("Voice & wake word"),
    HISTORY("Conversation history"),
    ADVANCED("Advanced"),
    HELP("Help & setup"),
    ABOUT("About & licenses")
}

@Composable
private fun SettingsPaneHeader(
    title: String,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.Filled.ArrowBack,
                contentDescription = "Back"
            )
        }
        Text(title, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun SettingsNavigationCard(
    title: String,
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(summary, style = MaterialTheme.typography.bodySmall)
            }
            Icon(
                Icons.Filled.KeyboardArrowRight,
                contentDescription = null
            )
        }
    }
}

@Composable
private fun SetupScreen(initialPaneName: String? = null) {
    val context = LocalContext.current
    val app = context.applicationContext as OpenAssistApp
    val repo = app.repo
    val scope = rememberCoroutineScope()
    var paneName by rememberSaveable { mutableStateOf(initialPaneName) }
    val currentPane = SettingsPane.entries.firstOrNull { it.name == paneName }

    val themeMode by repo.settings.themeMode.collectAsStateWithLifecycle(
        initialValue = SettingsRepository.THEME_MODE_AUTO
    )
    val setupMode by repo.settings.setupMode.collectAsStateWithLifecycle(initialValue = null)
    val dynamicColor by repo.settings.dynamicColorEnabled.collectAsStateWithLifecycle(
        initialValue = true
    )
    val homeDisplayOled by repo.settings.homeDisplayOled.collectAsStateWithLifecycle(
        initialValue = false
    )
    val homeDisplayKiosk by repo.settings.homeDisplayKiosk.collectAsStateWithLifecycle(
        initialValue = false
    )
    val speakerFocusEnabled by repo.settings.speakerFocusEnabled.collectAsStateWithLifecycle(
        initialValue = true
    )
    val profiles by repo.settings.profiles.collectAsStateWithLifecycle(initialValue = emptyList())
    val activeId by repo.settings.activeProfileId.collectAsStateWithLifecycle(initialValue = null)
    val voiceReplies by repo.settings.voiceReplies.collectAsStateWithLifecycle(initialValue = true)
    val chimeReplies by repo.settings.chimeReplies.collectAsStateWithLifecycle(initialValue = true)
    val chimeSound by repo.settings.chimeSound.collectAsStateWithLifecycle(
        initialValue = SettingsRepository.DEFAULT_CHIME_SOUND
    )
    val bargeInEnabled by repo.settings.bargeInEnabled.collectAsStateWithLifecycle(initialValue = true)
    val autoFollowUpEnabled by repo.settings.autoFollowUpEnabled.collectAsStateWithLifecycle(initialValue = true)
    val speechModelId by repo.settings.speechModelId.collectAsStateWithLifecycle(
        initialValue = SettingsRepository.DEFAULT_SPEECH_MODEL_ID
    )
    val allowShell by repo.settings.allowShell.collectAsStateWithLifecycle(initialValue = false)
    val debugSaveAudio by repo.settings.debugSaveAudio.collectAsStateWithLifecycle(
        initialValue = false
    )
    val maxToolCalls by repo.settings.maxToolCalls.collectAsStateWithLifecycle(
        initialValue = SettingsRepository.DEFAULT_MAX_TOOL_CALLS
    )
    val threads by repo.conversations.threads.collectAsStateWithLifecycle(initialValue = emptyList())
    val wakeEnabled by repo.settings.wakeWordEnabled.collectAsStateWithLifecycle(initialValue = false)
    val wakeWords by repo.settings.wakeWords.collectAsStateWithLifecycle(initialValue = emptyList())
    val hasWakePhrase = wakeWords.any { it.phrase.isNotBlank() }
    val wakeSensitivity by repo.settings.wakeWordSensitivity.collectAsStateWithLifecycle(initialValue = WakeWordDetector.DEFAULT_SENSITIVITY)
    val followUpListenSeconds by repo.settings.followUpListenSeconds.collectAsStateWithLifecycle(
        initialValue = dev.openassist.core.data.SettingsRepository.DEFAULT_FOLLOW_UP_LISTEN_SECONDS
    )
    val ttsVoiceName by repo.settings.ttsVoiceName.collectAsStateWithLifecycle(initialValue = null)
    val onDeviceVoiceName by repo.settings.onDeviceVoiceName.collectAsStateWithLifecycle(initialValue = null)
    val ttsEngine by repo.settings.ttsEngine.collectAsStateWithLifecycle(
        initialValue = SettingsRepository.TTS_ENGINE_PIPER
    )
    val activeSpec = TtsModels.byEngine(ttsEngine)
    val isSystemTts = activeSpec == null
    val activeOnDeviceVoice = activeSpec?.validVoiceName(onDeviceVoiceName)
    val activeVoiceName = if (isSystemTts) ttsVoiceName else activeOnDeviceVoice
    val audioInputDevice by repo.settings.audioInputDevice.collectAsStateWithLifecycle(initialValue = null)
    val audioOutputDevice by repo.settings.audioOutputDevice.collectAsStateWithLifecycle(initialValue = null)
    val continueWindowSeconds by repo.settings.wakeContinueWindowSeconds.collectAsStateWithLifecycle(
        initialValue = dev.openassist.core.data.SettingsRepository.DEFAULT_WAKE_CONTINUE_WINDOW_SECONDS
    )

    var roleAvailable by remember { mutableStateOf(false) }
    var roleHeld by remember { mutableStateOf(false) }
    var micGranted by remember { mutableStateOf(false) }
    var batteryUnrestricted by remember { mutableStateOf(false) }
    var fullScreenAllowed by remember { mutableStateOf(true) }
    var notificationsEnabled by remember { mutableStateOf(true) }
    var overlayAllowed by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ProviderConfig?>(null) }
    var existingKey by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var newWakePhraseDraft by remember { mutableStateOf("") }
    var sensitivityDraft by remember { mutableStateOf(WakeWordDetector.DEFAULT_SENSITIVITY) }
    var continueWindowDraft by remember { mutableStateOf(60f) }
    var followUpDraft by remember { mutableStateOf(3f) }
    var maxToolCallsDraft by remember { mutableStateOf(20f) }
    var showVoicePicker by remember { mutableStateOf(false) }
    var showInputPicker by remember { mutableStateOf(false) }
    var showOutputPicker by remember { mutableStateOf(false) }
    var calibrationWordId by remember { mutableStateOf<String?>(null) }
    var pendingMicAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val previewTts = remember { TtsSpeaker(context) }
    val previewChime = remember { AckChime(context) }
    var voiceOptions by remember { mutableStateOf<List<TtsVoiceInfo>>(emptyList()) }
    var ttsReady by remember { mutableStateOf(previewTts.isReady) }
    var modelReady by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var modelDownloadId by remember { mutableStateOf<String?>(null) }
    var modelDownloadProgress by remember { mutableStateOf(0f) }
    var modelStatusMessage by remember { mutableStateOf<String?>(null) }
    var ttsModelReady by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var ttsDownloadId by remember { mutableStateOf<String?>(null) }
    var ttsDownloadProgress by remember { mutableStateOf(0f) }
    var ttsStatusMessage by remember { mutableStateOf<String?>(null) }
    var debugAudioCount by remember { mutableStateOf(0) }

    DisposableEffect(previewTts) {
        fun refresh() {
            ttsReady = previewTts.isReady
            voiceOptions = if (previewTts.isReady) previewTts.voices() else emptyList()
        }
        previewTts.onReady = { refresh() }
        refresh()
        onDispose {
            previewTts.onReady = null
            previewTts.shutdown()
        }
    }
    LaunchedEffect(ttsEngine) {
        previewTts.selectEngine(ttsEngine)
    }
    LaunchedEffect(ttsVoiceName) {
        previewTts.selectSystemVoice(ttsVoiceName)
    }
    LaunchedEffect(activeOnDeviceVoice) {
        previewTts.selectOnDeviceVoice(activeOnDeviceVoice)
    }
    LaunchedEffect(audioOutputDevice) {
        previewTts.selectOutputDevice(audioOutputDevice)
        previewChime.selectOutputDevice(audioOutputDevice)
    }
    LaunchedEffect(chimeSound) {
        previewChime.selectSound(chimeSound)
    }
    DisposableEffect(previewChime) {
        onDispose { previewChime.shutdown() }
    }

    LaunchedEffect(Unit) {
        modelReady = withContext(Dispatchers.IO) {
            XAsrModels.all.associate { spec ->
                spec.id to XAsrModelStore.isReady(context, spec)
            }
        }
        ttsModelReady = withContext(Dispatchers.IO) {
            TtsModels.all.associate { spec ->
                spec.id to TtsModelStore.isReady(context, spec)
            }
        }
    }
    LaunchedEffect(paneName) {
        if (paneName == SettingsPane.ADVANCED.name) {
            debugAudioCount = withContext(Dispatchers.IO) {
                DebugAudioStore.listFiles(context).size
            }
        }
    }
    LaunchedEffect(wakeSensitivity) { sensitivityDraft = wakeSensitivity }
    LaunchedEffect(continueWindowSeconds) { continueWindowDraft = continueWindowSeconds.toFloat() }
    LaunchedEffect(followUpListenSeconds) { followUpDraft = followUpListenSeconds.toFloat() }
    LaunchedEffect(maxToolCalls) { maxToolCallsDraft = maxToolCalls.toFloat() }
    LaunchedEffect(wakeEnabled, wakeWords) {
        WakeWordService.sync(context, repo)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micNow = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        micGranted = micNow
        notificationsEnabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(notificationsEnabled)
        val action = pendingMicAction
        pendingMicAction = null
        if (micNow && action != null) {
            action()
        } else if (!micNow) {
            statusMessage = "Microphone permission is required for the wake word"
        }
    }

    fun withMicPermission(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            action()
        } else {
            pendingMicAction = action
            val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                permissions += Manifest.permission.POST_NOTIFICATIONS
            }
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }

    fun refreshRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            runCatching {
                roleAvailable = roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                roleHeld = roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        } else {
            // Pre-Android 10 default assistant is stored in the secure "assistant" setting.
            roleAvailable = true
            val assistant = runCatching {
                Settings.Secure.getString(context.contentResolver, "assistant")
            }.getOrNull()
            roleHeld = assistant?.startsWith(context.packageName) == true
        }
    }

    fun refreshWakePermissions() {
        micGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val powerManager = context.getSystemService(PowerManager::class.java)
        batteryUnrestricted = runCatching {
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
        fullScreenAllowed = runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            } else {
                true
            }
        }.getOrDefault(true)
        notificationsEnabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(true)
        overlayAllowed = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
    }

    fun openPackageSetting(action: String) {
        val uri = Uri.parse("package:${context.packageName}")
        val attempts = listOf(
            Intent(action, uri),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
        )
        for (intent in attempts) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
    }

    fun downloadModel(spec: XAsrModelSpec) {
        if (modelDownloadId != null) return
        modelDownloadId = spec.id
        modelDownloadProgress = 0f
        modelStatusMessage = "Downloading ${spec.displayName} model…"
        scope.launch {
            try {
                XAsrModelDownloader.download(context, spec) { progress ->
                    scope.launch { modelDownloadProgress = progress }
                }
                modelReady = modelReady + (spec.id to true)
                repo.settings.setSpeechModelId(spec.id)
                WakeWordService.sync(context, repo)
                modelStatusMessage = "${spec.displayName} model ready and set active"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                modelStatusMessage = e.message ?: "Download failed"
            } finally {
                modelDownloadId = null
                modelDownloadProgress = 0f
            }
        }
    }

    fun deleteModel(spec: XAsrModelSpec) {
        if (modelDownloadId != null || spec.isBundled) return
        scope.launch {
            if (speechModelId == spec.id) {
                repo.settings.setSpeechModelId(XAsrModels.DEFAULT_ID)
            }
            withContext(Dispatchers.IO) {
                XAsrModelStore.deleteModel(context, spec)
            }
            modelReady = modelReady + (spec.id to false)
            WakeWordService.sync(context, repo)
            modelStatusMessage = "${spec.displayName} model deleted"
        }
    }

    fun downloadTtsModel(spec: TtsModelSpec) {
        if (ttsDownloadId != null || ttsModelReady[spec.id] == true) return
        ttsDownloadId = spec.id
        ttsDownloadProgress = 0f
        ttsStatusMessage = "Downloading ${spec.displayName} model…"
        scope.launch {
            try {
                TtsModelDownloader.download(context, spec) { progress ->
                    scope.launch { ttsDownloadProgress = progress }
                }
                ttsModelReady = ttsModelReady + (spec.id to true)
                repo.settings.setTtsEngine(spec.engine)
                withContext(Dispatchers.IO) { OnDeviceTtsRuntime.preload(context, spec) }
                previewTts.refresh()
                ttsStatusMessage = "${spec.displayName} model ready and set active"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ttsStatusMessage = e.message ?: "Download failed"
            } finally {
                ttsDownloadId = null
                ttsDownloadProgress = 0f
            }
        }
    }

    fun deleteTtsModel(spec: TtsModelSpec) {
        if (ttsDownloadId != null) return
        scope.launch {
            if (ttsEngine == spec.engine) {
                repo.settings.setTtsEngine(SettingsRepository.TTS_ENGINE_SYSTEM)
            }
            previewTts.stop()
            withContext(Dispatchers.IO) {
                TtsModelStore.deleteModel(context, spec)
                OnDeviceTtsRuntime.release()
            }
            ttsModelReady = ttsModelReady + (spec.id to false)
            previewTts.refresh()
            ttsStatusMessage = "${spec.displayName} model deleted"
        }
    }

    LaunchedEffect(Unit) {
        refreshRole()
        refreshWakePermissions()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshRole()
                refreshWakePermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val readyPermissions = listOf(
        micGranted,
        notificationsEnabled,
        roleHeld || !roleAvailable,
        fullScreenAllowed,
        overlayAllowed,
        batteryUnrestricted
    ).count { it }
    val activeProvider = profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()
    val selectedVoice = voiceOptions.firstOrNull { it.name == activeVoiceName }
    val providerSummary = activeProvider?.displayName ?: "Not configured"
    val wakeSummary = if (wakeEnabled) "on" else "off"
    val voiceSummary = when {
        activeSpec != null && ttsModelReady[activeSpec.id] != true ->
            "${activeSpec.displayName} not downloaded"
        !ttsReady -> "Loading…"
        activeSpec == null && activeVoiceName == null -> "System default"
        activeSpec != null && activeVoiceName == null -> "${activeSpec.displayName} default"
        selectedVoice != null -> selectedVoice.displayLabel
        else -> "Unavailable"
    }
    val assistantSummary = when {
        !roleAvailable -> "Unavailable"
        roleHeld -> "Default assistant"
        else -> "Not default"
    }

    BackHandler {
        if (currentPane != null) {
            paneName = null
        } else {
            // Always return to the assistant view, even if Settings was opened
            // from a notification or another task without the assistant below.
            context.startActivity(
                AssistActivity.internalIntent(context)
                    .putExtra(AssistActivity.EXTRA_RETURN_TO_MAIN, true)
            )
            (context as? ComponentActivity)?.finish()
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                if (currentPane == null) {
                    Column {
                        Text("OpenAssist", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Local-first assistant for your own OpenAI-compatible or Anthropic host.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Provider: $providerSummary • Wake word: $wakeSummary",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Voice: $voiceSummary • Assistant: $assistantSummary",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    SettingsPaneHeader(
                        title = currentPane.title,
                        onBack = { paneName = null }
                    )
                }
            }

            when (currentPane) {
                null -> {
                    item {
                        SettingsSectionTitle("Voice controls")
                    }

                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Wake word listening", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        if (wakeEnabled) "Listening for ${wakeWords.size} phrase(s)." else "Wake word listener is off.",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ResetSettingButton("Listen for wake word", "Off") {
                                        scope.launch {
                                            repo.settings.setWakeWordEnabled(false)
                                            WakeWordService.stop(context)
                                        }
                                    }
                                    Switch(
                                        checked = wakeEnabled,
                                        onCheckedChange = { enabled ->
                                            if (enabled && !hasWakePhrase) {
                                                statusMessage = "Add a wake phrase first"
                                            } else if (!enabled) {
                                                scope.launch {
                                                    repo.settings.setWakeWordEnabled(false)
                                                    WakeWordService.stop(context)
                                                }
                                            } else {
                                                withMicPermission {
                                                    scope.launch {
                                                        repo.settings.setWakeWordEnabled(true)
                                                        WakeWordService.sync(context, repo)
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Speak replies", style = MaterialTheme.typography.titleMedium)
                            Text("Use Android TTS for streamed answers.", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResetSettingButton("Speak replies", "On") {
                                scope.launch { repo.settings.setVoiceReplies(true) }
                            }
                            Switch(
                                checked = voiceReplies,
                                onCheckedChange = { enabled ->
                                    scope.launch { repo.settings.setVoiceReplies(enabled) }
                                }
                            )
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Chime acknowledgement", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Let the assistant decide when to play a ding-bong chime instead of a spoken reply after completing a request.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ResetSettingButton("Chime acknowledgement", "On") {
                                    scope.launch { repo.settings.setChimeReplies(true) }
                                }
                                Switch(
                                    checked = chimeReplies,
                                    onCheckedChange = { enabled ->
                                        scope.launch { repo.settings.setChimeReplies(enabled) }
                                        if (enabled) previewChime.play()
                                    }
                                )
                            }
                        }
                        Text("Chime sound", style = MaterialTheme.typography.titleSmall)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val options = listOf(
                                SettingsRepository.CHIME_SOUND_DING to "Ding",
                                SettingsRepository.CHIME_SOUND_BONG to "Bong",
                                SettingsRepository.CHIME_SOUND_DING_BONG to "Ding-bong"
                            )
                            options.forEach { (id, label) ->
                                val selected = chimeSound == id
                                val select = {
                                    scope.launch { repo.settings.setChimeSound(id) }
                                    previewChime.selectSound(id)
                                    previewChime.play()
                                }
                                if (selected) {
                                    Button(onClick = select) { Text(label) }
                                } else {
                                    OutlinedButton(onClick = select) { Text(label) }
                                }
                            }
                        }
                        OutlinedButton(onClick = { previewChime.play() }) {
                            Text("Play sound")
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Barge-in", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Speak while the assistant is answering to interrupt it. Uses the bundled offline speech model; short acknowledgements like \"okay\" are ignored.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResetSettingButton("Barge-in", "On") {
                                scope.launch { repo.settings.setBargeInEnabled(true) }
                            }
                            Switch(
                                checked = bargeInEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch { repo.settings.setBargeInEnabled(enabled) }
                                }
                            )
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hands-free follow-ups", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Keep listening after a reply without the wake word. Turn off to require the wake word or mic tap for every request (better for background conversations).",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResetSettingButton("Hands-free follow-ups", "On") {
                                scope.launch { repo.settings.setAutoFollowUpEnabled(true) }
                            }
                            Switch(
                                checked = autoFollowUpEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch { repo.settings.setAutoFollowUpEnabled(enabled) }
                                }
                            )
                        }
                    }
                }
            }

                    item {
                        SettingsSectionTitle("More settings")
                    }

                    item {
                        SettingsNavigationCard(
                            title = "Display & appearance",
                            summary = buildString {
                                append(if (setupMode == SettingsRepository.SETUP_MODE_HOME) "Home Display" else "Phone Assistant")
                                append(" • ")
                                append(
                                    when (themeMode) {
                                        SettingsRepository.THEME_MODE_LIGHT -> "Light"
                                        SettingsRepository.THEME_MODE_DARK -> "Dark"
                                        else -> "Auto"
                                    }
                                )
                                append(" • Dynamic color ")
                                append(if (dynamicColor) "on" else "off")
                            },
                            onClick = { paneName = SettingsPane.DISPLAY.name }
                        )
                    }

                    item {
                        SettingsNavigationCard(
                            title = "Models & providers",
                            summary = if (profiles.isEmpty()) {
                                "No providers configured"
                            } else {
                                "$providerSummary • ${profiles.size} profile(s)"
                            },
                            onClick = { paneName = SettingsPane.PROVIDERS.name }
                        )
                    }

                    item {
                        SettingsNavigationCard(
                            title = "Voice & wake word",
                            summary = "Speech model, TTS voice, audio devices, wake phrases, sensitivity, and timing",
                            onClick = { paneName = SettingsPane.VOICE_WAKE.name }
                        )
                    }

                    item {
                        SettingsNavigationCard(
                            title = "Conversation history",
                            summary = if (threads.isEmpty()) {
                                "No conversations yet"
                            } else {
                                "${threads.size} conversation(s)"
                            },
                            onClick = { paneName = SettingsPane.HISTORY.name }
                        )
                    }

                    item {
                        SettingsNavigationCard(
                            title = "Advanced",
                            summary = "Shell access, tool-call limit, and wake-word speaker focus",
                            onClick = { paneName = SettingsPane.ADVANCED.name }
                        )
                    }

                    item {
                        SettingsNavigationCard(
                            title = "MCP & skills",
                            summary = "Manage MCP servers, built-in tools, and skills",
                            onClick = {
                                context.startActivity(Intent(context, McpActivity::class.java))
                            }
                        )
                    }

                    item {
                        SettingsNavigationCard(
                            title = "Help & setup",
                            summary = "Permissions, background status, and onboarding walkthrough",
                            onClick = { paneName = SettingsPane.HELP.name }
                        )
                    }

                    item {
                        SettingsNavigationCard(
                            title = "About & licenses",
                            summary = "App version, third-party libraries, models, and open-source licenses",
                            onClick = { paneName = SettingsPane.ABOUT.name }
                        )
                    }
                }

                SettingsPane.DISPLAY -> {
            item {
                AppearanceCard(
                    themeMode = themeMode,
                    dynamicColor = dynamicColor,
                    onSelect = { mode ->
                        scope.launch { repo.settings.setThemeMode(mode) }
                    },
                    onDynamicColorChange = { enabled ->
                        scope.launch { repo.settings.setDynamicColorEnabled(enabled) }
                    }
                )
            }

            item {
                InterfaceCard(
                    setupMode = setupMode,
                    homeDisplayOled = homeDisplayOled,
                    homeDisplayKiosk = homeDisplayKiosk,
                    onSelectMode = { mode ->
                        scope.launch {
                            repo.settings.setSetupMode(mode)
                            restartOpenAssist(context)
                        }
                    },
                    onSetHomeDisplayOled = { enabled ->
                        scope.launch { repo.settings.setHomeDisplayOled(enabled) }
                    },
                    onSetHomeDisplayKiosk = { enabled ->
                        scope.launch { repo.settings.setHomeDisplayKiosk(enabled) }
                    }
                )
            }

                    statusMessage?.let { message ->
                        item {
                            Text(message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                SettingsPane.PROVIDERS -> {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("LLM providers", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = {
                        val blank = repo.settings.newProfile()
                        existingKey = ""
                        editing = blank
                    }) { Text("Add") }
                }
            }

            if (profiles.isEmpty()) {
                item {
                    Text(
                        "No providers yet. Add an OpenAI-compatible or Anthropic endpoint above.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            items(activeProfilesFirst(profiles, activeId), key = { it.id }) { profile ->
                val isActive = profile.id == activeId
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    profile.displayName + if (isActive) "  ✓ active" else "",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    "${ProviderPresets.find(profile.presetId)?.label ?: profile.type.label} • ${profile.model}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    profile.baseUrl +
                                        if (profile.allowInsecureTls) "  (insecure allowed)" else "",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            IconButton(onClick = {
                                existingKey = repo.settings.getApiKey(profile.id)
                                editing = profile
                            }) { androidx.compose.material3.Icon(Icons.Default.Edit, contentDescription = "Edit") }
                            IconButton(onClick = {
                                scope.launch {
                                    repo.settings.deleteProfile(profile.id)
                                }
                            }) { androidx.compose.material3.Icon(Icons.Default.Delete, contentDescription = "Delete") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isActive) {
                                TextButton(onClick = {
                                    scope.launch {
                                        repo.settings.setActiveProfile(profile.id)
                                    }
                                }) { Text("Set active") }
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    statusMessage = try {
                                        repo.testConnection(profile, repo.settings.getApiKey(profile.id))
                                    } catch (e: Exception) {
                                        e.message ?: "Connection failed"
                                    }
                                }
                            }) { Text("Test") }
                        }
                    }
                }
            }

            statusMessage?.let { message ->
                item {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }

                }

                SettingsPane.VOICE_WAKE -> {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Speech model", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Used for voice input, barge-in, and timer/alarm stop commands. Recognition is always offline. X-ASR is a one-time download (~169 MB).",
                            style = MaterialTheme.typography.bodySmall
                        )
                        XAsrModels.all.forEach { spec ->
                            val ready = modelReady[spec.id] == true
                            val selected = speechModelId == spec.id
                            val downloading = modelDownloadId == spec.id
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            if (selected && ready) "${spec.displayName} · active" else spec.displayName,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(spec.summary, style = MaterialTheme.typography.bodySmall)
                                        if (!spec.isBundled) {
                                            Text(
                                                when {
                                                    downloading -> "Downloading ${(modelDownloadProgress * 100).toInt()}% of ${spec.sizeLabel}…"
                                                    ready -> "Ready · ${spec.sizeLabel} on device"
                                                    else -> "Not downloaded · ${spec.sizeLabel}"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (selected && !ready) {
                                            Text(
                                                "Selected but not downloaded; download it to enable voice input.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    when {
                                        downloading -> Text("${(modelDownloadProgress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                                        selected && ready -> Text("Active", style = MaterialTheme.typography.labelMedium)
                                        ready -> OutlinedButton(onClick = {
                                            scope.launch {
                                                repo.settings.setSpeechModelId(spec.id)
                                                WakeWordService.sync(context, repo)
                                                modelStatusMessage = "${spec.displayName} model set active"
                                            }
                                        }) { Text("Use") }
                                        else -> Button(onClick = { downloadModel(spec) }) { Text("Download") }
                                    }
                                }
                                if (downloading) {
                                    LinearWavyProgressIndicator(
                                        progress = { modelDownloadProgress },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (!spec.isBundled && ready) {
                                    TextButton(
                                        onClick = { deleteModel(spec) },
                                        enabled = modelDownloadId == null
                                    ) { Text("Delete") }
                                }
                            }
                        }
                        modelStatusMessage?.let { message ->
                            Text(
                                message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "TTS engine",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium
                            )
                            ResetSettingButton("TTS engine", "Piper") {
                                scope.launch {
                                    repo.settings.setTtsEngine(SettingsRepository.TTS_ENGINE_PIPER)
                                }
                                previewTts.stop()
                                previewTts.selectEngine(SettingsRepository.TTS_ENGINE_PIPER)
                            }
                        }
                        Text(
                            "Choose how replies are spoken. Piper is the lightweight default; KittenTTS and Kokoro are optional on-device models. Models run fully on-device after a one-time download.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    if (isSystemTts) "System TextToSpeech · active" else "System TextToSpeech",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "Uses Android's installed TTS engine. Network voices may need an internet connection.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (isSystemTts) {
                                Text("Active", style = MaterialTheme.typography.labelMedium)
                            } else {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        repo.settings.setTtsEngine(SettingsRepository.TTS_ENGINE_SYSTEM)
                                    }
                                }) { Text("Use") }
                            }
                        }
                        TtsModels.all.forEach { spec ->
                            val ready = ttsModelReady[spec.id] == true
                            val selected = ttsEngine == spec.engine
                            val downloading = ttsDownloadId == spec.id
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        if (selected && ready) "${spec.displayName} (on-device) · active"
                                        else "${spec.displayName} (on-device)",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(spec.summary, style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        when {
                                            downloading -> "Downloading ${(ttsDownloadProgress * 100).toInt()}% of ${spec.sizeLabel}…"
                                            ready -> "Ready · ${spec.sizeLabel} on device"
                                            else -> "Not downloaded · ${spec.sizeLabel}"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (selected && !ready) {
                                        Text(
                                            "Selected but not downloaded; download it to enable these voices.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                when {
                                    downloading -> Text(
                                        "${(ttsDownloadProgress * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    selected && ready -> Text("Active", style = MaterialTheme.typography.labelMedium)
                                    ready -> OutlinedButton(onClick = {
                                        scope.launch { repo.settings.setTtsEngine(spec.engine) }
                                    }) { Text("Use") }
                                    else -> Button(
                                        onClick = { downloadTtsModel(spec) },
                                        enabled = ttsDownloadId == null
                                    ) { Text("Download") }
                                }
                            }
                            if (downloading) {
                                LinearWavyProgressIndicator(
                                    progress = { ttsDownloadProgress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (ready) {
                                TextButton(
                                    onClick = { deleteTtsModel(spec) },
                                    enabled = ttsDownloadId == null
                                ) { Text("Delete") }
                            }
                        }
                        ttsStatusMessage?.let { message ->
                            Text(
                                message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "TTS voice",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium
                            )
                            ResetSettingButton(
                                "TTS voice",
                                if (activeSpec != null) "${activeSpec.displayName} default" else "System default"
                            ) {
                                scope.launch {
                                    if (isSystemTts) repo.settings.setTtsVoiceName(null)
                                    else repo.settings.setOnDeviceVoiceName(null)
                                }
                                previewTts.stop()
                                if (isSystemTts) previewTts.selectSystemVoice(null)
                                else previewTts.selectOnDeviceVoice(null)
                            }
                        }
                        val selectedVoice = voiceOptions.firstOrNull { it.name == activeVoiceName }
                        val defaultVoice = activeSpec?.voiceOptions?.firstOrNull {
                            it.name == activeSpec.defaultVoiceName
                        }
                        Text(
                            when {
                                activeSpec != null && ttsModelReady[activeSpec.id] != true ->
                                    "Download the ${activeSpec.displayName} model above to enable voices"
                                !ttsReady -> if (isSystemTts) "Loading system voices…"
                                    else "Loading ${activeSpec?.displayName ?: "on-device"} voices…"
                                activeVoiceName == null ->
                                    if (isSystemTts) "System default"
                                    else "Default (${defaultVoice?.displayName ?: "engine default"})"
                                selectedVoice != null -> selectedVoice.displayLabel
                                else -> "Saved voice unavailable — using the engine default"
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                enabled = ttsReady,
                                onClick = { showVoicePicker = true }
                            ) { Text("Choose voice") }
                            OutlinedButton(
                                enabled = ttsReady,
                                onClick = {
                                    previewTts.stop()
                                    if (isSystemTts) previewTts.selectSystemVoice(activeVoiceName)
                                    else previewTts.selectOnDeviceVoice(activeVoiceName)
                                    previewTts.speak("Hi, I'm OpenAssist. This is how my voice sounds.")
                                }
                            ) { Text("Play sample") }
                        }
                        Text(
                            if (activeSpec != null) {
                                "${activeSpec.displayName} voices run fully on-device using the downloaded model. " +
                                    "${activeSpec.voiceOptions.size} voice(s) are included."
                            } else {
                                "Voices are provided by the system TextToSpeech engine. Network voices may need an internet connection."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Audio devices", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Use a connected Bluetooth, USB, or wired device instead of the phone default. OpenAssist's own recording uses the selected microphone directly; routing for system speech recognition and TTS is best-effort on Android 12+.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Microphone", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    audioInputDevice?.let { AudioDevices.describeKey(it) }
                                        ?: "Phone default",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            OutlinedButton(onClick = { showInputPicker = true }) { Text("Choose") }
                            ResetSettingButton("Microphone", "Phone default") {
                                scope.launch {
                                    repo.settings.setAudioInputDevice(null)
                                    WakeWordService.sync(context, repo)
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Audio output", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    audioOutputDevice?.let { AudioDevices.describeKey(it) }
                                        ?: "Phone default",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            OutlinedButton(onClick = { showOutputPicker = true }) { Text("Choose") }
                            ResetSettingButton("Audio output", "Phone default") {
                                scope.launch { repo.settings.setAudioOutputDevice(null) }
                                previewTts.selectOutputDevice(null)
                            }
                        }
                        Text(
                            "If the selected device is disconnected, OpenAssist falls back to the phone default.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Wake word", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "On-device neural keyword spotting with custom phrases (no cloud or recording needed). Say a wake phrase to start a conversation; follow-up questions are listened for automatically.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Listen for wake word", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Runs a foreground microphone listener while enabled.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ResetSettingButton("Listen for wake word", "Off") {
                                    scope.launch {
                                        repo.settings.setWakeWordEnabled(false)
                                        WakeWordService.stop(context)
                                    }
                                }
                                Switch(
                                    checked = wakeEnabled,
                                    onCheckedChange = { enabled ->
                                        if (enabled && !hasWakePhrase) {
                                            statusMessage = "Add a wake phrase first"
                                        } else if (!enabled) {
                                            scope.launch {
                                                repo.settings.setWakeWordEnabled(false)
                                                WakeWordService.stop(context)
                                            }
                                        } else {
                                            withMicPermission {
                                                scope.launch {
                                                    repo.settings.setWakeWordEnabled(true)
                                                    WakeWordService.sync(context, repo)
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        }
                        if (wakeWords.isEmpty()) {
                            Text(
                                "No wake phrases yet.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        wakeWords.forEach { word ->
                            WakeWordSettingsRow(
                                word = word,
                                onPhraseCommit = { phrase ->
                                    scope.launch {
                                        repo.settings.updateWakeWordPhrase(word.id, phrase)
                                        WakeWordService.sync(context, repo)
                                    }
                                },
                                onCalibrate = {
                                    WakeWordService.stop(context)
                                    calibrationWordId = word.id
                                },
                                onResetCalibration = {
                                    scope.launch {
                                        repo.settings.setWakeWordThreshold(word.id, null)
                                        WakeWordService.sync(context, repo)
                                        statusMessage = "Calibration reset for \"${word.phrase}\""
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        repo.settings.deleteWakeWord(word.id)
                                        if (wakeWords.size <= 1) {
                                            repo.settings.setWakeWordEnabled(false)
                                            WakeWordService.stop(context)
                                        } else {
                                            WakeWordService.sync(context, repo)
                                        }
                                    }
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = newWakePhraseDraft,
                                onValueChange = { newWakePhraseDraft = it },
                                label = { Text("Add wake phrase") },
                                placeholder = { Text("e.g. Okay Assistant") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            Button(onClick = {
                                val phrase = newWakePhraseDraft.trim()
                                if (phrase.isBlank()) {
                                    statusMessage = "Enter a wake phrase"
                                } else {
                                    withMicPermission {
                                        scope.launch {
                                            repo.settings.saveWakeWord(WakeWordConfig(phrase = phrase))
                                            repo.settings.setWakeWordEnabled(true)
                                            WakeWordService.sync(context, repo)
                                            newWakePhraseDraft = ""
                                            statusMessage = "Wake phrase added"
                                        }
                                    }
                                }
                            }) { Text("Add") }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${wakeWords.size} wake phrase(s) configured",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            ResetSettingButton("Wake phrases", "default") {
                                scope.launch {
                                    repo.settings.resetWakeWords()
                                    WakeWordService.sync(context, repo)
                                    statusMessage = "Wake phrases reset to defaults"
                                }
                            }
                        }
                        if (hasWakePhrase) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Default wake sensitivity: ${(sensitivityDraft * 100).toInt()}%",
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                ResetSettingButton("Wake sensitivity", "50%") {
                                    sensitivityDraft = WakeWordDetector.DEFAULT_SENSITIVITY
                                    scope.launch {
                                        repo.settings.setWakeWordSensitivity(WakeWordDetector.DEFAULT_SENSITIVITY)
                                        WakeWordService.sync(context, repo)
                                    }
                                }
                            }
                            Slider(
                                value = sensitivityDraft,
                                onValueChange = { sensitivityDraft = it },
                                onValueChangeFinished = {
                                    scope.launch {
                                        repo.settings.setWakeWordSensitivity(sensitivityDraft)
                                        WakeWordService.sync(context, repo)
                                    }
                                },
                                valueRange = 0f..1f
                            )
                            Text(
                                "Calibrate each phrase from its row. The default sensitivity is used for phrases without calibration.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            "Conversation behavior",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Continue conversation window: ${formatWindow(continueWindowDraft.roundToInt())} (default 1 min)",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            ResetSettingButton("Continue conversation window", "1 min") {
                                continueWindowDraft =
                                    dev.openassist.core.data.SettingsRepository.DEFAULT_WAKE_CONTINUE_WINDOW_SECONDS.toFloat()
                                scope.launch {
                                    repo.settings.setWakeContinueWindowSeconds(
                                        dev.openassist.core.data.SettingsRepository.DEFAULT_WAKE_CONTINUE_WINDOW_SECONDS
                                    )
                                }
                            }
                        }
                        Slider(
                            value = continueWindowDraft,
                            onValueChange = { continueWindowDraft = it },
                            onValueChangeFinished = {
                                val rounded = ((continueWindowDraft / 5f).roundToInt() * 5)
                                    .coerceIn(
                                        dev.openassist.core.data.SettingsRepository.MIN_WAKE_CONTINUE_WINDOW_SECONDS,
                                        dev.openassist.core.data.SettingsRepository.MAX_WAKE_CONTINUE_WINDOW_SECONDS
                                    )
                                continueWindowDraft = rounded.toFloat()
                                scope.launch {
                                    repo.settings.setWakeContinueWindowSeconds(rounded)
                                }
                            },
                            valueRange =
                                dev.openassist.core.data.SettingsRepository.MIN_WAKE_CONTINUE_WINDOW_SECONDS.toFloat()..
                                dev.openassist.core.data.SettingsRepository.MAX_WAKE_CONTINUE_WINDOW_SECONDS.toFloat()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Follow-up listening time: ${formatWindow(followUpDraft.roundToInt())} (default 3 s)",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            ResetSettingButton("Follow-up listening time", "3 s") {
                                followUpDraft =
                                    dev.openassist.core.data.SettingsRepository.DEFAULT_FOLLOW_UP_LISTEN_SECONDS.toFloat()
                                scope.launch {
                                    repo.settings.setFollowUpListenSeconds(
                                        dev.openassist.core.data.SettingsRepository.DEFAULT_FOLLOW_UP_LISTEN_SECONDS
                                    )
                                }
                            }
                        }
                        Slider(
                            value = followUpDraft,
                            onValueChange = { followUpDraft = it },
                            onValueChangeFinished = {
                                val rounded = followUpDraft.roundToInt()
                                    .coerceIn(
                                        dev.openassist.core.data.SettingsRepository.MIN_FOLLOW_UP_LISTEN_SECONDS,
                                        dev.openassist.core.data.SettingsRepository.MAX_FOLLOW_UP_LISTEN_SECONDS
                                    )
                                followUpDraft = rounded.toFloat()
                                scope.launch {
                                    repo.settings.setFollowUpListenSeconds(rounded)
                                }
                            },
                            valueRange =
                                dev.openassist.core.data.SettingsRepository.MIN_FOLLOW_UP_LISTEN_SECONDS.toFloat()..
                                dev.openassist.core.data.SettingsRepository.MAX_FOLLOW_UP_LISTEN_SECONDS.toFloat()
                        )
                        Text(
                            "During a voice conversation, say “stop” or go silent to end it. Wake phrases are matched on-device; if detection is unreliable, calibrate sensitivity or add a clearer phrase.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            statusMessage?.let { message ->
                item {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }

                }

                SettingsPane.HISTORY -> {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Conversation history", style = MaterialTheme.typography.titleMedium)
                    if (threads.isNotEmpty()) {
                        TextButton(onClick = {
                            scope.launch {
                                repo.clearConversations()
                            }
                        }) { Text("Clear all") }
                    }
                }
            }

            if (threads.isEmpty()) {
                item {
                    Text("No conversations yet.", style = MaterialTheme.typography.bodyMedium)
                }
            }

            items(threads, key = { it.id }) { thread ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                context.startActivity(
                                    AssistActivity.internalIntent(context)
                                        .putExtra(AssistActivity.EXTRA_THREAD_ID, thread.id)
                                        .putExtra(
                                            AssistActivity.EXTRA_RETURN_TO_SETTINGS_PANE,
                                            SettingsPane.HISTORY.name
                                        )
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(thread.title, maxLines = 2)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                repo.deleteConversation(thread.id)
                            }
                        }) { androidx.compose.material3.Icon(Icons.Default.Delete, contentDescription = "Delete conversation") }
                    }
                }
            }

            statusMessage?.let { message ->
                item {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }

                }

                SettingsPane.ADVANCED -> {
            item {
                SettingsSectionTitle("Advanced")
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Save debug audio", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Saves 16 kHz mono WAV copies of microphone audio sent to speech recognition, including wake-word handoff, under files/debug-audio. Off by default and stays on device.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ResetSettingButton("Save debug audio", "Off") {
                                    scope.launch { repo.settings.setDebugSaveAudio(false) }
                                }
                                Switch(
                                    checked = debugSaveAudio,
                                    onCheckedChange = { enabled ->
                                        scope.launch { repo.settings.setDebugSaveAudio(enabled) }
                                    }
                                )
                            }
                        }
                        Text(
                            "Saved recordings: $debugAudioCount · files/debug-audio",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            enabled = debugAudioCount > 0,
                            onClick = {
                                scope.launch {
                                    val deleted = withContext(Dispatchers.IO) {
                                        DebugAudioStore.clear(context)
                                    }
                                    debugAudioCount = withContext(Dispatchers.IO) {
                                        DebugAudioStore.listFiles(context).size
                                    }
                                    statusMessage = if (deleted > 0) {
                                        "Deleted $deleted debug recording(s)"
                                    } else {
                                        "No debug recordings to clear"
                                    }
                                }
                            }
                        ) { Text("Clear debug audio") }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Allow shell commands", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Let the LLM run /system/bin/sh commands in the app sandbox. No root. Tool calls are not shown in the chat transcript, so enable only when you trust the configured model and tools.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ResetSettingButton("Allow shell commands", "Off") {
                                    scope.launch { repo.settings.setAllowShell(false) }
                                }
                                Switch(
                                    checked = allowShell,
                                    onCheckedChange = { enabled ->
                                        scope.launch { repo.settings.setAllowShell(enabled) }
                                    }
                                )
                            }
                        }
                        if (allowShell) {
                            Text(
                                "Warning: the model can modify app files and run any command available to the app. Disable when not needed.",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Max tool calls: ${maxToolCallsDraft.roundToInt()} (default 20)",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium
                            )
                            ResetSettingButton("Max tool calls", "20") {
                                maxToolCallsDraft =
                                    SettingsRepository.DEFAULT_MAX_TOOL_CALLS.toFloat()
                                scope.launch {
                                    repo.settings.setMaxToolCalls(
                                        SettingsRepository.DEFAULT_MAX_TOOL_CALLS
                                    )
                                }
                            }
                        }
                        Slider(
                            value = maxToolCallsDraft,
                            onValueChange = { maxToolCallsDraft = it },
                            onValueChangeFinished = {
                                val rounded = maxToolCallsDraft.roundToInt()
                                    .coerceIn(
                                        SettingsRepository.MIN_TOOL_CALL_LIMIT,
                                        SettingsRepository.MAX_TOOL_CALL_LIMIT
                                    )
                                maxToolCallsDraft = rounded.toFloat()
                                scope.launch {
                                    repo.settings.setMaxToolCalls(rounded)
                                }
                            },
                            valueRange =
                                SettingsRepository.MIN_TOOL_CALL_LIMIT.toFloat()..
                                SettingsRepository.MAX_TOOL_CALL_LIMIT.toFloat()
                        )
                        Text(
                            "Maximum number of tool calls the model may make in one reply before it stops.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Follow only wake-word speaker",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    "Uses a loose speaker-similarity check on the wake phrase to ignore background voices such as TV dialogue for that conversation.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ResetSettingButton("Follow only wake-word speaker", "On") {
                                    scope.launch { repo.settings.setSpeakerFocusEnabled(true) }
                                }
                                Switch(
                                    checked = speakerFocusEnabled,
                                    onCheckedChange = { enabled ->
                                        scope.launch {
                                            repo.settings.setSpeakerFocusEnabled(enabled)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            statusMessage?.let { message ->
                item {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }

                }

                SettingsPane.HELP -> {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Permissions & background",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                "$readyPermissions of 6 ready",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (readyPermissions == 6) {
                                    openAssistSuccessColor()
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        PermissionStatusRow(
                            title = "Microphone",
                            detail = "Required for speech recognition, wake word recording, and hands-free listening.",
                            granted = micGranted,
                            actionLabel = "Allow",
                            onAction = { withMicPermission {} }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (roleHeld || !roleAvailable) {
                                    Icons.Filled.CheckCircle
                                } else {
                                    Icons.Filled.RadioButtonUnchecked
                                },
                                contentDescription = if (roleHeld || !roleAvailable) "Enabled" else "Not enabled",
                                tint = if (roleHeld || !roleAvailable) {
                                    openAssistSuccessColor()
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("Default assistant", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    when {
                                        !roleAvailable -> "This device does not expose the assistant role."
                                        roleHeld -> "OpenAssist is currently the default digital assistant."
                                        else -> "OpenAssist is not selected as the default assistant yet."
                                    },
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (roleAvailable && !roleHeld) {
                                    Button(onClick = {
                                        if (!openSettingsIntent(context, android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS)) {
                                            openSettingsIntent(context, android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                                        }
                                    }) { Text("Choose assistant app") }
                                    Text(
                                        "If the chooser does not open, use Settings → Apps → Default apps → Digital assistant app and pick OpenAssist.",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                        PermissionStatusRow(
                            title = "Notifications",
                            detail = "Needed for the wake-word listener notification and lock-screen trigger.",
                            granted = notificationsEnabled,
                            actionLabel = "Allow notifications",
                            onAction = {
                                try {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (_: Exception) {
                                    openPackageSetting(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                }
                            }
                        )
                        PermissionStatusRow(
                            title = "Lock-screen launch",
                            detail = "Allows full-screen notifications so a wake-word trigger can open over the lock screen.",
                            granted = fullScreenAllowed,
                            actionLabel = "Allow lock-screen launch",
                            onAction = {
                                if (Build.VERSION.SDK_INT >= 34) {
                                    openPackageSetting(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                                } else {
                                    openPackageSetting(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                }
                            }
                        )
                        PermissionStatusRow(
                            title = "Display over other apps",
                            detail = "Lets OpenAssist open from the background on newer Android.",
                            granted = overlayAllowed,
                            actionLabel = "Allow background launch",
                            onAction = {
                                openPackageSetting(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                            }
                        )
                        PermissionStatusRow(
                            title = "Background running",
                            detail = "Prevents Android from killing wake listening while the screen is off.",
                            granted = batteryUnrestricted,
                            actionLabel = "Allow background running",
                            onAction = {
                                openPackageSetting(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            }
                        )
                        Text(
                            "After granting a system permission, press Back to return here — statuses update automatically.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            item {
                SettingsSectionTitle("Help & setup")
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Setup walkthrough", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Run the first-time onboarding again for permissions, provider, wake word, and voice.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedButton(onClick = {
                            context.startActivity(
                                Intent(context, OnboardingActivity::class.java)
                                    .putExtra(OnboardingActivity.EXTRA_FROM_SETTINGS, true)
                            )
                        }) { Text("Run onboarding again") }
                    }
                }
            }

            statusMessage?.let { message ->
                item {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }

                }

                SettingsPane.ABOUT -> {
                    item {
                        AboutLicensesSection(appVersion = rememberAppVersion())
                    }
                }
            }

            item {
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    editing?.let { profile ->
        ProfileEditorDialog(
            profile = profile,
            existingKey = existingKey,
            existingProfileNames = profiles
                .filterNot { it.id == profile.id }
                .map { it.name.ifBlank { it.displayName } },
            repo = repo,
            onDismiss = { editing = null },
            onSave = { saved, key ->
                scope.launch {
                    repo.settings.saveProfile(saved, key)
                    editing = null
                    statusMessage = "Saved ${saved.displayName}"
                }
            }
        )
    }

    if (showVoicePicker) {
        VoicePickerDialog(
            voices = voiceOptions,
            selectedName = activeVoiceName,
            onDismiss = { showVoicePicker = false },
            onSelect = { name ->
                scope.launch {
                    if (isSystemTts) repo.settings.setTtsVoiceName(name)
                    else repo.settings.setOnDeviceVoiceName(name)
                }
                previewTts.stop()
                if (isSystemTts) previewTts.selectSystemVoice(name)
                else previewTts.selectOnDeviceVoice(name)
                previewTts.speak("Hi, I'm OpenAssist. This is how my voice sounds.")
                showVoicePicker = false
            }
        )
    }

    if (showInputPicker) {
        AudioDevicePickerDialog(
            title = "Choose microphone",
            selectedKey = audioInputDevice,
            loadChoices = { AudioDevices.inputChoices(context) },
            onDismiss = { showInputPicker = false },
            onSelect = { key ->
                scope.launch {
                    repo.settings.setAudioInputDevice(key)
                    WakeWordService.sync(context, repo)
                }
                showInputPicker = false
            }
        )
    }

    if (showOutputPicker) {
        AudioDevicePickerDialog(
            title = "Choose audio output",
            selectedKey = audioOutputDevice,
            loadChoices = { AudioDevices.outputChoices(context) },
            onDismiss = { showOutputPicker = false },
            onSelect = { key ->
                scope.launch { repo.settings.setAudioOutputDevice(key) }
                previewTts.selectOutputDevice(key)
                showOutputPicker = false
            }
        )
    }

    val calibrationWord = wakeWords.firstOrNull { it.id == calibrationWordId }
    if (calibrationWord != null) {
        val phrase = calibrationWord.phrase.trim().ifBlank { "Hey Assistant" }
        WakeWordCalibrationDialog(
            phrase = phrase,
            inputDeviceKey = audioInputDevice,
            onDismiss = {
                calibrationWordId = null
                scope.launch { WakeWordService.sync(context, repo) }
            },
            onApply = { _, result ->
                scope.launch {
                    repo.settings.setWakeWordThreshold(calibrationWord.id, result.threshold)
                    WakeWordService.sync(context, repo)
                    statusMessage =
                        "Calibrated \"$phrase\" at ${(result.sensitivity * 100).roundToInt()}% " +
                        "(${result.detections}/${result.attempts} detected)"
                    calibrationWordId = null
                }
            }
        )
    }
}

@Composable
private fun WakeWordSettingsRow(
    word: WakeWordConfig,
    onPhraseCommit: (String) -> Unit,
    onCalibrate: () -> Unit,
    onResetCalibration: () -> Unit,
    onDelete: () -> Unit
) {
    var phrase by remember(word.id) { mutableStateOf(word.phrase) }
    LaunchedEffect(word.phrase) {
        if (phrase.trim() != word.phrase.trim()) phrase = word.phrase
    }
    LaunchedEffect(phrase) {
        delay(500)
        val trimmed = phrase.trim()
        if (trimmed.isNotEmpty() && trimmed != word.phrase) {
            onPhraseCommit(trimmed)
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = phrase,
                onValueChange = { phrase = it },
                label = { Text("Wake phrase") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete wake phrase")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                word.threshold?.let { threshold ->
                    "Calibrated: ${(WakeWordTuning.sensitivityForThreshold(threshold) * 100).roundToInt()}%"
                } ?: "Using default sensitivity",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = if (word.threshold != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (word.threshold != null) {
                TextButton(onClick = onResetCalibration) { Text("Reset") }
            }
            OutlinedButton(onClick = onCalibrate) {
                Text(if (word.threshold == null) "Calibrate" else "Recalibrate")
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    detail: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (granted) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = if (granted) "Enabled" else "Not enabled",
            tint = if (granted) openAssistSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        if (!granted) {
            OutlinedButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun SettingsSectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp)
    )
}

@Composable
private fun AudioDevicePickerDialog(
    title: String,
    selectedKey: String?,
    loadChoices: () -> List<AudioDeviceChoice>,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit
) {
    var choices by remember { mutableStateOf(loadChoices()) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 640.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Select a connected device. If it is disconnected later, OpenAssist falls back to the phone default.",
                    style = MaterialTheme.typography.bodySmall
                )
                LazyColumn(modifier = Modifier.heightIn(max = 440.dp)) {
                    item {
                        VoiceRow(
                            title = "Phone default",
                            subtitle = "Follow system audio routing",
                            selected = selectedKey == null,
                            onClick = { onSelect(null) }
                        )
                    }
                    items(choices, key = { it.key }) { choice ->
                        VoiceRow(
                            title = choice.label,
                            subtitle = "Connected device",
                            selected = selectedKey == choice.key,
                            onClick = { onSelect(choice.key) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { choices = loadChoices() }) { Text("Refresh") }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}
