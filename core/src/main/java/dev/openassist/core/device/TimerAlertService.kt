package dev.openassist.core.device

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that plays a looping alarm sound + vibration and shows an
 * ongoing full-screen alert notification for finished OpenAssist timers.
 */
class TimerAlertService : Service() {
    companion object {
        const val ACTION_START = "dev.openassist.action.TIMER_ALERT_START"
        const val ACTION_DISMISS = "dev.openassist.action.TIMER_ALERT_DISMISS"
        const val ACTION_DISMISSED = "dev.openassist.action.TIMER_ALERT_DISMISSED"
        const val EXTRA_TIMER_ID = "timer_id"
        const val EXTRA_LABEL = "label"
        const val EXTRA_TITLE = "title"
        private const val ALERT_ACTIVITY = "dev.openassist.TimerAlertActivity"
        private const val CHANNEL_ID = "openassist_timer_alert_v2"
        private const val NOTIFICATION_ID = 4301

        @Volatile
        var activeAlertId: String? = null
            private set

        @Volatile
        var activeAlertTitle: String = ""
            private set

        fun start(
            context: Context,
            timerId: String,
            label: String,
            title: String = "Timer finished"
        ) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, TimerAlertService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_TIMER_ID, timerId)
                .putExtra(EXTRA_LABEL, label)
                .putExtra(EXTRA_TITLE, title)
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (_: Exception) {
                TimerNotifications.notifyFinished(
                    appContext,
                    DeviceTimer(id = timerId, label = label, endAtMillis = System.currentTimeMillis())
                )
            }
        }

        fun dismiss(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, TimerAlertService::class.java)
                .setAction(ACTION_DISMISS)
            runCatching { appContext.startService(intent) }
                .onFailure { appContext.stopService(Intent(appContext, TimerAlertService::class.java)) }
        }
    }

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var currentLabel: String = "Timer finished"
    private var currentTitle: String = "Timer finished"
    private var currentTimerId: String = ""
    private var alertActive: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISS) {
            stopAlert()
            return START_NOT_STICKY
        }
        currentTimerId = intent?.getStringExtra(EXTRA_TIMER_ID).orEmpty()
        currentLabel = intent?.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { "Finished" }
        currentTitle = intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Timer finished" }
        if (intent?.action == ACTION_START) {
            startAlert()
        }
        return START_NOT_STICKY
    }

    private fun startAlert() {
        ensureChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            stopSelf()
            return
        }
        activeAlertId = currentTimerId
        activeAlertTitle = currentTitle
        if (!alertActive) {
            alertActive = true
            startLoopingSound()
            startVibration()
            acquireWakeLock()
        }
        launchAlertActivity()
    }

    private fun launchAlertActivity() {
        val intent = Intent()
            .setClassName(this, ALERT_ACTIVITY)
            .setAction(ACTION_START)
            .putExtra(EXTRA_TIMER_ID, currentTimerId)
            .putExtra(EXTRA_LABEL, currentLabel)
            .putExtra(EXTRA_TITLE, currentTitle)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        if (Settings.canDrawOverlays(this)) {
            runCatching { startActivity(intent) }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Timer alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Full-screen alerts with looping alarm sound for finished timers"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val alertIntent = Intent()
            .setClassName(this, ALERT_ACTIVITY)
            .setAction(ACTION_START)
            .putExtra(EXTRA_TIMER_ID, currentTimerId)
            .putExtra(EXTRA_LABEL, currentLabel)
            .putExtra(EXTRA_TITLE, currentTitle)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            this,
            10,
            alertIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val dismissIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, TimerAlertService::class.java).setAction(ACTION_DISMISS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(currentTitle)
            .setContentText(currentLabel)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(pending)
            .setFullScreenIntent(pending, true)
            .addAction(0, "Dismiss", dismissIntent)
            .build()
    }

    private fun startLoopingSound() {
        if (player != null) return
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return
        runCatching {
            val mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(this@TimerAlertService, uri)
                isLooping = true
                prepare()
                start()
            }
            player = mediaPlayer
        }
    }

    @Suppress("MissingPermission")
    private fun startVibration() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        } ?: return
        this.vibrator = vibrator
        runCatching {
            val pattern = longArrayOf(0, 500, 250, 500)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, 0)
            }
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        runCatching {
            val lock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "openassist:timer-alert"
            )
            lock.acquire()
            wakeLock = lock
        }
    }

    @Suppress("MissingPermission")
    private fun stopAlert() {
        alertActive = false
        activeAlertId = null
        activeAlertTitle = ""
        releaseMedia()
        runCatching { vibrator?.cancel() }
        vibrator = null
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
        sendBroadcast(Intent(ACTION_DISMISSED).setPackage(packageName))
        stopSelf()
    }

    private fun releaseMedia() {
        runCatching {
            player?.stop()
        }
        runCatching {
            player?.release()
        }
        player = null
    }

    @Suppress("MissingPermission")
    override fun onDestroy() {
        activeAlertId = null
        activeAlertTitle = ""
        releaseMedia()
        runCatching { vibrator?.cancel() }
        vibrator = null
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        super.onDestroy()
    }
}
