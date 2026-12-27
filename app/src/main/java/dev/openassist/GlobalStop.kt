package dev.openassist

import android.content.Context
import android.content.Intent
import dev.openassist.core.device.TimerAlertService

/** Wake-word-free "stop" broadcast + dismissal of app and system alarms/timers. */
object GlobalStop {
    const val ACTION_STOP_ALL = "dev.openassist.action.STOP_ALL"

    fun dismiss(context: Context) {
        context.sendBroadcast(
            Intent(ACTION_STOP_ALL).setPackage(context.packageName)
        )
        TimerAlertService.dismiss(context)
    }
}
