@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.openassist.ui

import android.Manifest
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.openassist.OpenAssistApp
import dev.openassist.openAssistSuccessColor
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.WakeWordConfig
import dev.openassist.core.provider.ProviderPresets
import dev.openassist.core.wake.WakeWordDetector
import dev.openassist.core.wake.WakeWordTuning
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
import dev.openassist.wake.WakeWordService
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class SetupMode(
    val id: String,
    val title: String,
    val subtitle: String,
    val description: String
) {
    PHONE(
        id = SettingsRepository.SETUP_MODE_PHONE,
        title = "Gemini App Replacement",
        subtitle = "On my everyday phone",
        description = "Use OpenAssist like Gemini: summon it with the assistant gesture or button, ask by voice, and talk hands-free with the screen off."
    ),
    HOME(
        id = SettingsRepository.SETUP_MODE_HOME,
        title = "Google Home Setup",
        subtitle = "Stationary microphone / speaker in my home",
        description = "Turn an older phone or tablet into an always-listening home assistant that hears your wake phrase from across the room."
    )
}

private const val TOTAL_STEPS = 6

@Composable
fun OnboardingScreen(onFinish: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpenAssistApp
    val repo = app.repo
    val scope = rememberCoroutineScope()

    val profiles by repo.settings.profiles.collectAsStateWithLifecycle(initialValue = emptyList())
    val activeId by repo.settings.activeProfileId.collectAsStateWithLifecycle(initialValue = null)
    val persistedMode by repo.settings.setupMode.collectAsStateWithLifecycle(initialValue = null)
    val wakePhrase by repo.settings.wakeWordPhrase.collectAsStateWithLifecycle(initialValue = "Hey Assistant")
    val wakeWords by repo.settings.wakeWords.collectAsStateWithLifecycle(initialValue = emptyList())
    val wakeSensitivity by repo.settings.wakeWordSensitivity.collectAsStateWithLifecycle(
        initialValue = WakeWordDetector.DEFAULT_SENSITIVITY
    )
    val configuredWakeWords = wakeWords.filter { it.phrase.isNotBlank() }
    val calibratedWakeCount = configuredWakeWords.count { it.threshold != null }
    val calibratedWakeSensitivity = configuredWakeWords.firstOrNull()?.threshold
        ?.let { WakeWordTuning.sensitivityForThreshold(it) }
    val ttsVoiceName by repo.settings.ttsVoiceName.collectAsStateWithLifecycle(initialValue = null)
    val onDeviceVoiceName by repo.settings.onDeviceVoiceName.collectAsStateWithLifecycle(initialValue = null)
    val ttsEngine by repo.settings.ttsEngine.collectAsStateWithLifecycle(
        initialValue = SettingsRepository.TTS_ENGINE_PIPER
    )
    val activeSpec = TtsModels.byEngine(ttsEngine)
    val isOnDevice = activeSpec != null
    val onDeviceVoice = activeSpec?.validVoiceName(onDeviceVoiceName)
    val activeVoiceName = if (isOnDevice) onDeviceVoice else ttsVoiceName
    val audioInputDevice by repo.settings.audioInputDevice.collectAsStateWithLifecycle(initialValue = null)
    val audioOutputDevice by repo.settings.audioOutputDevice.collectAsStateWithLifecycle(initialValue = null)

    var step by rememberSaveable { mutableStateOf(0) }
    var selectedModeId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedMode = SetupMode.entries.firstOrNull { it.id == selectedModeId }

    var roleAvailable by remember { mutableStateOf(false) }
    var roleHeld by remember { mutableStateOf(false) }
    var micGranted by remember { mutableStateOf(false) }
    var batteryUnrestricted by remember { mutableStateOf(false) }
    var fullScreenAllowed by remember { mutableStateOf(true) }
    var notificationsEnabled by remember { mutableStateOf(true) }
    var overlayAllowed by remember { mutableStateOf(false) }

    var editingProfile by remember { mutableStateOf<ProviderConfig?>(null) }
    var existingKey by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var phraseDraft by remember { mutableStateOf("Hey Assistant") }
    var calibrationQueue by remember { mutableStateOf<List<WakeWordConfig>>(emptyList()) }
    var calibrationIndex by remember { mutableStateOf(0) }
    var calibrationApplying by remember { mutableStateOf(false) }
    var showVoicePicker by remember { mutableStateOf(false) }
    var pendingMicAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var micRequested by remember { mutableStateOf(false) }
    var notificationRequested by remember { mutableStateOf(false) }

    val previewTts = remember { TtsSpeaker(context) }
    var voiceOptions by remember { mutableStateOf<List<TtsVoiceInfo>>(emptyList()) }
    var ttsReady by remember { mutableStateOf(previewTts.isReady) }
    var speechModelReady by remember { mutableStateOf(false) }
    var speechDownloadId by remember { mutableStateOf<String?>(null) }
    var speechDownloadProgress by remember { mutableStateOf(0f) }
    var speechStatusMessage by remember { mutableStateOf<String?>(null) }
    var ttsModelReady by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var ttsDownloadId by remember { mutableStateOf<String?>(null) }
    var ttsDownloadProgress by remember { mutableStateOf(0f) }
    var ttsStatusMessage by remember { mutableStateOf<String?>(null) }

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
    LaunchedEffect(onDeviceVoice) {
        previewTts.selectOnDeviceVoice(onDeviceVoice)
    }
    LaunchedEffect(audioOutputDevice) {
        previewTts.selectOutputDevice(audioOutputDevice)
    }
    LaunchedEffect(Unit) {
        speechModelReady = withContext(Dispatchers.IO) {
            XAsrModelStore.isReady(context, XAsrModels.XASR_ZH_EN_480)
        }
        ttsModelReady = withContext(Dispatchers.IO) {
            TtsModels.all.associate { spec ->
                spec.id to TtsModelStore.isReady(context, spec)
            }
        }
    }

    fun downloadSpeechModel(spec: XAsrModelSpec) {
        if (speechDownloadId != null || speechModelReady) return
        speechDownloadId = spec.id
        speechDownloadProgress = 0f
        speechStatusMessage = "Downloading ${spec.displayName}…"
        scope.launch {
            try {
                XAsrModelDownloader.download(context, spec) { progress ->
                    scope.launch { speechDownloadProgress = progress }
                }
                speechModelReady = true
                repo.settings.setSpeechModelId(spec.id)
                WakeWordService.sync(context, repo)
                speechStatusMessage = "${spec.displayName} ready and set active"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                speechStatusMessage = e.message ?: "Download failed"
            } finally {
                speechDownloadId = null
                speechDownloadProgress = 0f
            }
        }
    }

    fun downloadTtsModel(spec: TtsModelSpec) {
        if (ttsDownloadId != null || ttsModelReady[spec.id] == true) return
        ttsDownloadId = spec.id
        ttsDownloadProgress = 0f
        ttsStatusMessage = "Downloading ${spec.displayName}…"
        scope.launch {
            try {
                TtsModelDownloader.download(context, spec) { progress ->
                    scope.launch { ttsDownloadProgress = progress }
                }
                ttsModelReady = ttsModelReady + (spec.id to true)
                repo.settings.setTtsEngine(spec.engine)
                withContext(Dispatchers.IO) { OnDeviceTtsRuntime.preload(context, spec) }
                previewTts.refresh()
                ttsStatusMessage = "${spec.displayName} ready and set active"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ttsStatusMessage = e.message ?: "Download failed"
            } finally {
                ttsDownloadId = null
                ttsDownloadProgress = 0f
            }
        }
    }

    fun useSystemTts() {
        scope.launch {
            repo.settings.setTtsEngine(SettingsRepository.TTS_ENGINE_SYSTEM)
            previewTts.stop()
            previewTts.selectEngine(SettingsRepository.TTS_ENGINE_SYSTEM)
            ttsStatusMessage = "Using Android system TextToSpeech"
        }
    }

    LaunchedEffect(persistedMode) {
        if (selectedModeId == null && persistedMode != null) {
            selectedModeId = persistedMode
        }
    }
    LaunchedEffect(step) {
        statusMessage = null
    }
    LaunchedEffect(wakePhrase) {
        if (phraseDraft != wakePhrase) phraseDraft = wakePhrase
    }
    LaunchedEffect(phraseDraft) {
        delay(500)
        val existing = repo.settings.wakeWords.first().firstOrNull()
        if (phraseDraft.isNotBlank() && existing != null && phraseDraft.trim() != existing.phrase) {
            repo.settings.updateWakeWordPhrase(existing.id, phraseDraft)
        }
    }

    fun refreshPermissions() {
        micGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            runCatching {
                roleAvailable = roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                roleHeld = roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        } else {
            roleAvailable = true
            val assistant = runCatching {
                Settings.Secure.getString(context.contentResolver, "assistant")
            }.getOrNull()
            roleHeld = assistant?.startsWith(context.packageName) == true
        }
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

    fun openAssistantRoleSettings() {
        val opened = runCatching {
            context.startActivity(
                Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
        if (!opened) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    fun openNotificationSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure {
            openPackageSetting(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        }
    }

    fun runPendingMicActionIfGranted() {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        val action = pendingMicAction ?: return
        pendingMicAction = null
        action()
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshPermissions()
        if (granted) runPendingMicActionIfGranted() else pendingMicAction = null
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshPermissions()
    }

    fun withMicPermission(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingMicAction = action
            if (micRequested) {
                openPackageSetting(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            } else {
                micRequested = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationRequested) {
            notificationRequested = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    LaunchedEffect(Unit) { refreshPermissions() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissions()
                runPendingMicActionIfGranted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = step > 0) { step-- }

    val readyPermissions = listOf(
        micGranted,
        notificationsEnabled,
        roleHeld || !roleAvailable,
        fullScreenAllowed,
        overlayAllowed,
        batteryUnrestricted
    ).count { it }
    val canContinue = when (step) {
        0 -> selectedMode != null
        2 -> profiles.isNotEmpty()
        3 -> phraseDraft.isNotBlank()
        else -> true
    }
    val nextHint = when {
        step == 0 && selectedMode == null -> "Choose how you'll use OpenAssist to continue."
        step == 2 && profiles.isEmpty() -> "Add and save a provider profile to continue."
        step == 3 && phraseDraft.isBlank() -> "Enter a wake phrase to continue."
        else -> null
    }

    fun selectMode(mode: SetupMode) {
        selectedModeId = mode.id
        scope.launch { repo.settings.setSetupMode(mode.id) }
    }

    fun previewVoice(name: String?) {
        previewTts.stop()
        if (isOnDevice) previewTts.selectOnDeviceVoice(name) else previewTts.selectSystemVoice(name)
        previewTts.speak("Hi, I'm OpenAssist. This is how my voice sounds.")
    }

    fun startCalibration() {
        scope.launch {
            val phrase = phraseDraft.trim().ifBlank { "Hey Assistant" }
            val stored = repo.settings.wakeWords.first()
            val first = stored.firstOrNull()
            val words = if (first == null) {
                repo.settings.saveWakeWord(WakeWordConfig(phrase = phrase))
                repo.settings.wakeWords.first()
            } else if (first.phrase.trim() != phrase) {
                repo.settings.saveWakeWord(first.copy(phrase = phrase, threshold = null))
                repo.settings.wakeWords.first()
            } else {
                stored
            }
            calibrationQueue = words.filter { it.phrase.isNotBlank() }
            calibrationIndex = 0
        }
    }

    fun finishSetup() {
        scope.launch {
            val modeId = selectedModeId ?: SettingsRepository.SETUP_MODE_PHONE
            repo.settings.setSetupMode(modeId)
            repo.settings.setOnboardingCompleted(true)
            val wakePhrase = phraseDraft.trim().ifBlank { "Hey Assistant" }
            val existingWake = repo.settings.wakeWords.first().firstOrNull()
            if (existingWake == null) {
                repo.settings.saveWakeWord(WakeWordConfig(phrase = wakePhrase))
            } else if (existingWake.phrase.trim() != wakePhrase) {
                repo.settings.updateWakeWordPhrase(existingWake.id, wakePhrase)
            }
            repo.settings.setWakeWordEnabled(true)
            WakeWordService.sync(context, repo)
            onFinish()
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        "OpenAssist",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "First-time setup",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SurfacePill("Step ${step + 1} of $TOTAL_STEPS")
            }
            Spacer(Modifier.height(14.dp))
            LinearWavyProgressIndicator(
                progress = { (step + 1f) / TOTAL_STEPS },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
            Spacer(Modifier.height(18.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (step) {
                    0 -> ModeStep(selectedMode, ::selectMode)
                    1 -> PermissionsStep(
                        mode = selectedMode,
                        micGranted = micGranted,
                        notificationsEnabled = notificationsEnabled,
                        roleAvailable = roleAvailable,
                        roleHeld = roleHeld,
                        fullScreenAllowed = fullScreenAllowed,
                        overlayAllowed = overlayAllowed,
                        batteryUnrestricted = batteryUnrestricted,
                        readyCount = readyPermissions,
                        onRequestMic = {
                            withMicPermission {}
                        },
                        onRequestNotifications = ::requestNotifications,
                        onRequestRole = ::openAssistantRoleSettings,
                        onRequestFullScreen = {
                            if (Build.VERSION.SDK_INT >= 34) {
                                openPackageSetting(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                            } else {
                                openPackageSetting(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            }
                        },
                        onRequestOverlay = {
                            openPackageSetting(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                        },
                        onRequestBattery = {
                            openPackageSetting(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        }
                    )
                    2 -> ProviderStep(
                        profiles = profiles,
                        activeId = activeId,
                        statusMessage = statusMessage,
                        onAdd = {
                            existingKey = ""
                            editingProfile = repo.settings.newProfile()
                        },
                        onEdit = { profile ->
                            existingKey = repo.settings.getApiKey(profile.id)
                            editingProfile = profile
                        },
                        onSetActive = { profile ->
                            scope.launch {
                                repo.settings.setActiveProfile(profile.id)
                                statusMessage = "Active provider: ${profile.displayName}"
                            }
                        },
                        onTest = { profile ->
                            scope.launch {
                                statusMessage = try {
                                    repo.testConnection(profile, repo.settings.getApiKey(profile.id))
                                } catch (e: Exception) {
                                    e.message ?: "Connection failed"
                                }
                            }
                        }
                    )
                    3 -> WakeWordStep(
                        mode = selectedMode,
                        phraseDraft = phraseDraft,
                        onPhraseChange = { phraseDraft = it },
                        phraseCount = configuredWakeWords.size.coerceAtLeast(1),
                        calibratedCount = calibratedWakeCount,
                        sensitivity = calibratedWakeSensitivity ?: wakeSensitivity,
                        statusMessage = statusMessage,
                        onCalibrate = { withMicPermission { startCalibration() } }
                    )
                    4 -> VoiceStep(
                        mode = selectedMode,
                        speechModelReady = speechModelReady,
                        speechDownloading = speechDownloadId != null,
                        speechDownloadProgress = speechDownloadProgress,
                        speechStatusMessage = speechStatusMessage,
                        onDownloadSpeech = { downloadSpeechModel(XAsrModels.XASR_ZH_EN_480) },
                        ttsReady = ttsReady,
                        onDeviceName = activeSpec?.displayName ?: "",
                        ttsEngine = ttsEngine,
                        ttsVoiceName = activeVoiceName,
                        voiceOptions = voiceOptions,
                        ttsModelReady = ttsModelReady,
                        ttsDownloadId = ttsDownloadId,
                        ttsDownloadProgress = ttsDownloadProgress,
                        ttsStatusMessage = ttsStatusMessage,
                        onDownloadTts = { downloadTtsModel(it) },
                        onUseSystemTts = { useSystemTts() },
                        onChooseVoice = { showVoicePicker = true },
                        onPlaySample = { previewVoice(activeVoiceName) }
                    )
                    else -> DoneStep(
                        mode = selectedMode,
                        profiles = profiles,
                        activeId = activeId,
                        wakePhrases = configuredWakeWords.map { it.phrase.trim() }
                            .ifEmpty { listOf(phraseDraft.trim().ifBlank { "Hey Assistant" }) },
                        calibratedWakeCount = calibratedWakeCount,
                        ttsVoiceName = activeVoiceName,
                        voiceOptions = voiceOptions,
                        readyPermissions = readyPermissions,
                        totalPermissions = 6
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            nextHint?.let { hint ->
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (step > 0) {
                    TextButton(onClick = { step-- }) { Text("Back") }
                } else {
                    Spacer(Modifier.width(1.dp))
                }
                Button(
                    enabled = canContinue,
                    onClick = {
                        if (step >= TOTAL_STEPS - 1) finishSetup() else step++
                    }
                ) {
                    Text(if (step >= TOTAL_STEPS - 1) "Start using OpenAssist" else "Continue")
                }
            }
        }
    }

    editingProfile?.let { profile ->
        ProfileEditorDialog(
            profile = profile,
            existingKey = existingKey,
            existingProfileNames = profiles
                .filterNot { it.id == profile.id }
                .map { it.name.ifBlank { it.displayName } },
            repo = repo,
            onDismiss = { editingProfile = null },
            onSave = { saved, key ->
                scope.launch {
                    repo.settings.saveProfile(saved, key)
                    editingProfile = null
                    statusMessage = "Saved ${saved.displayName}"
                }
            }
        )
    }

    val calibrationWord = calibrationQueue.getOrNull(calibrationIndex)
    if (calibrationWord != null) {
        val phrase = calibrationWord.phrase.trim().ifBlank { "Hey Assistant" }
        val total = calibrationQueue.size
        val completedBefore = calibrationIndex
        key(calibrationWord.id) {
            WakeWordCalibrationDialog(
                phrase = phrase,
                inputDeviceKey = audioInputDevice,
                stepLabel = "Phrase ${calibrationIndex + 1} of $total",
                onDismiss = {
                    calibrationApplying = false
                    calibrationQueue = emptyList()
                    calibrationIndex = 0
                    if (completedBefore > 0) {
                        statusMessage = "Calibrated $completedBefore of $total wake phrase(s)"
                    }
                    scope.launch { WakeWordService.sync(context, repo) }
                },
                onApply = { _, result ->
                    if (!calibrationApplying) {
                        calibrationApplying = true
                        scope.launch {
                            try {
                                repo.settings.setWakeWordThreshold(
                                    calibrationWord.id,
                                    result.threshold
                                )
                                if (calibrationIndex + 1 < calibrationQueue.size) {
                                    calibrationIndex += 1
                                } else {
                                    calibrationQueue = emptyList()
                                    calibrationIndex = 0
                                    WakeWordService.sync(context, repo)
                                    statusMessage = "Calibrated all $total wake phrase(s)"
                                }
                            } finally {
                                calibrationApplying = false
                            }
                        }
                    }
                }
            )
        }
    }

    if (showVoicePicker) {
        VoicePickerDialog(
            voices = voiceOptions,
            selectedName = activeVoiceName,
            onDismiss = { showVoicePicker = false },
            onSelect = { name ->
                scope.launch {
                    if (isOnDevice) repo.settings.setOnDeviceVoiceName(name)
                    else repo.settings.setTtsVoiceName(name)
                }
                previewVoice(name)
                showVoicePicker = false
            }
        )
    }
}

@Composable
private fun SurfacePill(text: String) {
    Box(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary
        )
    }
}

@Composable
private fun OnboardingCard(
    modifier: Modifier = Modifier,
    borderColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            borderColor ?: MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun StepHeader(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ModeStep(selected: SetupMode?, onSelect: (SetupMode) -> Unit) {
    StepHeader(
        "How will you use OpenAssist?",
        "Pick the setup that sounds most like you. It only changes the guidance — you can adjust anything later."
    )
    SetupMode.entries.forEach { mode ->
        val isSelected = selected == mode
        OnboardingCard(
            modifier = Modifier.clickable { onSelect(mode) },
            borderColor = if (isSelected) MaterialTheme.colorScheme.primary else null
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (mode == SetupMode.PHONE) Icons.Filled.PhoneAndroid else Icons.Filled.Home,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        mode.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        mode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else null,
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                mode.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PermissionsStep(
    mode: SetupMode?,
    micGranted: Boolean,
    notificationsEnabled: Boolean,
    roleAvailable: Boolean,
    roleHeld: Boolean,
    fullScreenAllowed: Boolean,
    overlayAllowed: Boolean,
    batteryUnrestricted: Boolean,
    readyCount: Int,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestRole: () -> Unit,
    onRequestFullScreen: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestBattery: () -> Unit
) {
    StepHeader(
        "Enable permissions",
        "$readyCount of 6 ready. Grant what you need now; OpenAssist works best when everything is allowed."
    )
    OnboardingCard {
        PermissionRow(
            title = "Microphone",
            detail = "Required for voice recognition, recording your wake phrase, and hands-free listening.",
            granted = micGranted,
            actionLabel = if (micGranted) "" else "Allow",
            onAction = onRequestMic
        )
        PermissionRow(
            title = "Notifications",
            detail = "Shows the wake-word listener notification and lets the phone wake for a conversation.",
            granted = notificationsEnabled,
            actionLabel = "Allow",
            onAction = onRequestNotifications
        )
        PermissionRow(
            title = "Default assistant",
            detail = if (mode == SetupMode.HOME) {
                "Optional for a home device, but lets the assistant button open OpenAssist on some devices."
            } else {
                "Lets your phone's assistant gesture and button open OpenAssist instead of Gemini."
            },
            granted = roleHeld || !roleAvailable,
            actionLabel = "Choose",
            onAction = onRequestRole,
            note = if (!roleAvailable) "This device does not expose the assistant role." else null
        )
        PermissionRow(
            title = "Lock-screen launch",
            detail = "Allows full-screen notifications so a wake-word trigger can open over the lock screen.",
            granted = fullScreenAllowed,
            actionLabel = "Allow",
            onAction = onRequestFullScreen
        )
        PermissionRow(
            title = "Display over other apps",
            detail = "Lets OpenAssist bring the assistant to the foreground from the background on newer Android.",
            granted = overlayAllowed,
            actionLabel = "Allow",
            onAction = onRequestOverlay
        )
        PermissionRow(
            title = "Background running",
            detail = "Keeps Android from killing the wake-word listener while the screen is off.",
            granted = batteryUnrestricted,
            actionLabel = "Allow",
            onAction = onRequestBattery
        )
    }
    Text(
        "Tip: after granting a system permission, press Back to return here — the checkmarks update automatically.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun PermissionRow(
    title: String,
    detail: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    note: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (granted) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = if (granted) "Enabled" else "Not enabled",
            tint = if (granted) openAssistSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            note?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
        if (!granted && actionLabel.isNotBlank()) {
            OutlinedButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun ProviderStep(
    profiles: List<ProviderConfig>,
    activeId: String?,
    statusMessage: String?,
    onAdd: () -> Unit,
    onEdit: (ProviderConfig) -> Unit,
    onSetActive: (ProviderConfig) -> Unit,
    onTest: (ProviderConfig) -> Unit
) {
    StepHeader(
        "Connect your first LLM",
        "OpenAssist talks to any OpenAI-compatible or Anthropic host. Add a profile with your base URL, model, and API key."
    )
    val orderedProfiles = activeProfilesFirst(profiles, activeId)
    if (orderedProfiles.isEmpty()) {
        OnboardingCard {
            Text(
                "No provider yet",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "Tap Add provider profile to choose a preset (OpenAI, Anthropic, DeepSeek, LM Studio, or generic). Your API key is stored encrypted on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    orderedProfiles.forEach { profile ->
        val isActive = profile.id == activeId
        OnboardingCard(
            borderColor = if (isActive) MaterialTheme.colorScheme.primary else null
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    profile.displayName + if (isActive) "  ✓ active" else "",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "${ProviderPresets.find(profile.presetId)?.label ?: profile.type.label} • ${profile.model}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    profile.baseUrl + if (profile.allowInsecureTls) "  (insecure allowed)" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!isActive) {
                    TextButton(onClick = { onSetActive(profile) }) { Text("Set active") }
                }
                TextButton(onClick = { onTest(profile) }) { Text("Test") }
                TextButton(onClick = { onEdit(profile) }) { Text("Edit") }
            }
        }
    }
    Button(onClick = onAdd) {
        Text(if (profiles.isEmpty()) "Add provider profile" else "Add another profile")
    }
    statusMessage?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun WakeWordStep(
    mode: SetupMode?,
    phraseDraft: String,
    onPhraseChange: (String) -> Unit,
    phraseCount: Int,
    calibratedCount: Int,
    sensitivity: Float,
    statusMessage: String?,
    onCalibrate: () -> Unit
) {
    val phraseLabel = if (phraseCount == 1) "1 wake phrase" else "$phraseCount wake phrases"
    val calibrationLabel = when {
        calibratedCount <= 0 -> "not calibrated"
        calibratedCount >= phraseCount -> "all calibrated"
        else -> "$calibratedCount of $phraseCount calibrated"
    }
    val buttonLabel = when {
        calibratedCount > 0 && phraseCount > 1 -> "Recalibrate all $phraseCount phrases"
        calibratedCount > 0 -> "Recalibrate by voice"
        phraseCount > 1 -> "Calibrate all $phraseCount phrases"
        else -> "Calibrate by voice"
    }
    StepHeader(
        "Set up your wake phrases",
        "Wake-word detection runs entirely on this device and never goes to the cloud."
    )
    OnboardingCard {
        OutlinedTextField(
            value = phraseDraft,
            onValueChange = onPhraseChange,
            label = { Text("First wake phrase") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Text(
            if (mode == SetupMode.HOME) {
                "Place the device where it can hear you, keep it powered, and say a wake phrase to start talking."
            } else {
                "Say a wake phrase from across the room or the lock screen to start a conversation hands-free."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Defaults: “Hey Assistant” and “Okay Assistant”.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "$phraseLabel • $calibrationLabel • first phrase sensitivity ${(sensitivity * 100).roundToInt()}%",
            style = MaterialTheme.typography.bodySmall,
            color = if (calibratedCount > 0) openAssistSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Calibrate by voice walks through each configured phrase in turn. Add, remove, or recalibrate phrases later in Settings.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(
            enabled = phraseDraft.isNotBlank(),
            onClick = onCalibrate
        ) { Text(buttonLabel) }
    }
    statusMessage?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun VoiceStep(
    mode: SetupMode?,
    speechModelReady: Boolean,
    speechDownloading: Boolean,
    speechDownloadProgress: Float,
    speechStatusMessage: String?,
    onDownloadSpeech: () -> Unit,
    ttsReady: Boolean,
    onDeviceName: String,
    ttsEngine: String,
    ttsVoiceName: String?,
    voiceOptions: List<TtsVoiceInfo>,
    ttsModelReady: Map<String, Boolean>,
    ttsDownloadId: String?,
    ttsDownloadProgress: Float,
    ttsStatusMessage: String?,
    onDownloadTts: (TtsModelSpec) -> Unit,
    onUseSystemTts: () -> Unit,
    onChooseVoice: () -> Unit,
    onPlaySample: () -> Unit
) {
    val selectedVoice = voiceOptions.firstOrNull { it.name == ttsVoiceName }
    val speechSpec = XAsrModels.XASR_ZH_EN_480
    StepHeader(
        "Voice and speech models",
        "Download the offline speech model so voice input works. Replies can use Android system TextToSpeech or one of the on-device voice models."
    )
    OnboardingCard {
        Text(
            "Speech recognition",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            if (speechModelReady) {
                "${speechSpec.displayName} is ready."
            } else {
                "${speechSpec.displayName} is not downloaded · ${speechSpec.sizeLabel}. Required for hands-free voice input."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (speechModelReady) openAssistSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (speechDownloading) {
            Text(
                "Downloading ${(speechDownloadProgress * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodySmall
            )
            LinearWavyProgressIndicator(
                progress = { speechDownloadProgress },
                modifier = Modifier.fillMaxWidth()
            )
        } else if (!speechModelReady) {
            Button(
                enabled = !speechDownloading,
                onClick = onDownloadSpeech
            ) { Text("Download speech model") }
        }
        speechStatusMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    OnboardingCard {
        Text(
            "Current voice",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            when {
                !ttsReady -> if (onDeviceName.isNotBlank()) "$onDeviceName model not downloaded (Settings → Voice & wake word)" else "Loading system voices…"
                ttsVoiceName == null -> "Engine default"
                selectedVoice != null -> selectedVoice.displayLabel
                else -> "Saved voice unavailable — using the engine default"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = ttsReady,
                onClick = onChooseVoice
            ) { Text("Choose voice") }
            OutlinedButton(
                enabled = ttsReady,
                onClick = onPlaySample
            ) { Text("Play sample") }
        }
        Text(
            if (onDeviceName.isNotBlank()) {
                "$onDeviceName runs fully on-device."
            } else if (mode == SetupMode.HOME) {
                "For a stationary speaker, pick a voice that is easy to hear across the room. Network voices may need Wi-Fi."
            } else {
                "Voices come from your phone's TextToSpeech engine. Network voices may need an internet connection."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (ttsEngine != SettingsRepository.TTS_ENGINE_SYSTEM) {
            OutlinedButton(onClick = onUseSystemTts) {
                Text("Use Android system TextToSpeech instead")
            }
        }
    }
    OnboardingCard {
        Text(
            "On-device voice models",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        TtsModels.all.forEach { spec ->
            val ready = ttsModelReady[spec.id] == true
            val downloading = ttsDownloadId == spec.id
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    spec.displayName + if (ttsEngine == spec.engine) "  ✓ active" else "",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    if (ready) "Ready" else "Not downloaded · ${spec.sizeLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ready) openAssistSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (downloading) {
                    Text(
                        "Downloading ${(ttsDownloadProgress * 100).roundToInt()}%",
                        style = MaterialTheme.typography.bodySmall
                    )
                    LinearWavyProgressIndicator(
                        progress = { ttsDownloadProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Button(
                        enabled = !ready && ttsDownloadId == null,
                        onClick = { onDownloadTts(spec) }
                    ) { Text(if (ready) "Downloaded" else "Download and use") }
                }
            }
        }
        ttsStatusMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DoneStep(
    mode: SetupMode?,
    profiles: List<ProviderConfig>,
    activeId: String?,
    wakePhrases: List<String>,
    calibratedWakeCount: Int,
    ttsVoiceName: String?,
    voiceOptions: List<TtsVoiceInfo>,
    readyPermissions: Int,
    totalPermissions: Int
) {
    val activeProfile = profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()
    val selectedVoice = voiceOptions.firstOrNull { it.name == ttsVoiceName }
    StepHeader(
        "You're all set",
        "Here's your setup. You can change any of this later in Settings — including running this walkthrough again."
    )
    OnboardingCard {
        SummaryRow("Setup type", mode?.title ?: "Gemini App Replacement")
        SummaryRow("LLM provider", activeProfile?.displayName ?: "Not selected")
        SummaryRow(
            "Wake phrases",
            wakePhrases.joinToString(", ") { "“$it”" } +
                if (calibratedWakeCount > 0) " ($calibratedWakeCount calibrated)" else ""
        )
        SummaryRow(
            "TTS voice",
            when {
                ttsVoiceName == null -> "Engine default"
                selectedVoice != null -> selectedVoice.displayLabel
                else -> "Saved voice unavailable"
            }
        )
        SummaryRow("Permissions", "$readyPermissions of $totalPermissions enabled")
    }
    Text(
        if (mode == SetupMode.HOME) {
            "Keep the device plugged in and place it where it can hear your wake phrases. The listener runs in the background while enabled."
        } else {
            "Tap Start using OpenAssist and try saying one of your wake phrases or using the assistant gesture. Say “stop” to end a voice conversation."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Start
    )
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.4f)
        )
    }
}
