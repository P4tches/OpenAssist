package dev.openassist

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.openassist.core.data.SettingsRepository
import dev.openassist.core.device.TimerAlertService
import dev.openassist.core.voice.StopCommandListener
import dev.openassist.voice.XAsrModels
import dev.openassist.voice.XAsrStreamingTranscriber
import dev.openassist.wake.WakeWordRuntime
import kotlinx.coroutines.launch

class TimerAlertActivity : ComponentActivity() {
    private var label by mutableStateOf("Finished")
    private var title by mutableStateOf("Timer finished")
    private var audioInputDeviceKey: String? = null
    private var speechModelId: String = XAsrModels.DEFAULT_ID
    private var debugSaveAudio: Boolean = false
    private lateinit var stopCommandListener: StopCommandListener

    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        label = intent?.getStringExtra(TimerAlertService.EXTRA_LABEL)
            ?.takeIf { it.isNotBlank() } ?: "Finished"
        title = intent?.getStringExtra(TimerAlertService.EXTRA_TITLE)
            ?.takeIf { it.isNotBlank() } ?: "Timer finished"
        stopCommandListener = StopCommandListener(
            createTranscriber = {
                XAsrStreamingTranscriber(
                    context = applicationContext,
                    inputDeviceKeyProvider = { audioInputDeviceKey },
                    modelIdProvider = { speechModelId },
                    debugSaveAudioProvider = { debugSaveAudio }
                )
            },
            onStop = {
                runOnUiThread {
                    GlobalStop.dismiss(this@TimerAlertActivity)
                    finish()
                }
            }
        )
        val repo = (application as OpenAssistApp).repo
        lifecycleScope.launch {
            repo.settings.audioInputDevice.collect { audioInputDeviceKey = it }
        }
        lifecycleScope.launch {
            repo.settings.speechModelId.collect { speechModelId = it }
        }
        lifecycleScope.launch {
            repo.settings.debugSaveAudio.collect { debugSaveAudio = it }
        }
        setContent {
            val themeMode by repo.settings.themeMode.collectAsStateWithLifecycle(
                initialValue = SettingsRepository.THEME_MODE_AUTO
            )
            val dynamicColor by repo.settings.dynamicColorEnabled.collectAsStateWithLifecycle(
                initialValue = true
            )
            BackHandler { dismiss() }
            OpenAssistTheme(themeMode, dynamicColor) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Alarm,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                        Text(
                            title,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            label,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 12.dp, bottom = 28.dp),
                            textAlign = TextAlign.Center
                        )
                        Button(onClick = { dismiss() }) {
                            Text("Dismiss")
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        label = intent.getStringExtra(TimerAlertService.EXTRA_LABEL)
            ?.takeIf { it.isNotBlank() } ?: label
        title = intent.getStringExtra(TimerAlertService.EXTRA_TITLE)
            ?.takeIf { it.isNotBlank() } ?: title
    }

    override fun onStart() {
        super.onStart()
        WakeWordRuntime.conversationActive = true
        stopCommandListener.start()
        ContextCompat.registerReceiver(
            this,
            dismissReceiver,
            IntentFilter(TimerAlertService.ACTION_DISMISSED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        stopCommandListener.stop()
        runCatching { unregisterReceiver(dismissReceiver) }
        if (!WakeWordRuntime.assistantVisible) {
            WakeWordRuntime.conversationActive = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        stopCommandListener.release()
        super.onDestroy()
    }

    private fun dismiss() {
        TimerAlertService.dismiss(applicationContext)
        finish()
    }
}
