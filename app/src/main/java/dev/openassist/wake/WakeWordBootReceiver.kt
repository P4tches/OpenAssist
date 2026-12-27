package dev.openassist.wake

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.openassist.OpenAssistApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal fun shouldRestoreWakeWord(enabled: Boolean, phrases: List<String>, micGranted: Boolean): Boolean =
    enabled && micGranted && phrases.any { it.isNotBlank() }

/** Restores or prompts to restore the wake-word listener after reboot/update. */
class WakeWordBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? OpenAssistApp ?: return
        val pending = goAsync()
        val boot = intent?.action == Intent.ACTION_BOOT_COMPLETED
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = app.repo
                val enabled = repo.settings.wakeWordEnabled.first()
                val words = repo.settings.wakeWords.first()
                val micGranted = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (!shouldRestoreWakeWord(enabled, words.map { it.phrase }, micGranted)) {
                    return@launch
                }
                val phrase = words
                    .mapNotNull { it.phrase.trim().takeIf { p -> p.isNotBlank() } }
                    .joinToString(" / ")
                    .takeIf { it.isNotBlank() }
                if (boot && Build.VERSION.SDK_INT >= 34) {
                    // Android 14+ restricts starting microphone foreground services
                    // directly from BOOT_COMPLETED; ask the user to tap instead.
                    WakeWordService.postResumeNotification(context, phrase)
                } else if (!WakeWordService.start(context)) {
                    WakeWordService.postResumeNotification(context, phrase)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
