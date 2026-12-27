package dev.openassist.core.device

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class DeviceAlarm(
    val id: String = UUID.randomUUID().toString().take(8),
    val hour: Int,
    val minutes: Int,
    val label: String = "",
    /** 1=Sunday..7=Saturday; empty means one-shot. */
    val days: List<Int> = emptyList(),
    val nextTriggerAt: Long = 0L
)

class DeviceAlarmStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("openassist_device_alarms", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun list(): List<DeviceAlarm> = decode(prefs.getString(KEY, null))
        .sortedWith(compareBy({ it.nextTriggerAt }, { it.hour }, { it.minutes }))

    @Synchronized
    fun add(alarm: DeviceAlarm) {
        val updated = list().filterNot { it.id == alarm.id } + alarm
        save(updated)
    }

    @Synchronized
    fun remove(id: String): DeviceAlarm? {
        val all = list()
        val removed = all.firstOrNull { it.id == id } ?: return null
        save(all.filterNot { it.id == id })
        return removed
    }

    private fun decode(raw: String?): List<DeviceAlarm> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(DeviceAlarm.serializer()), raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<DeviceAlarm>) {
        prefs.edit()
            .putString(KEY, json.encodeToString(ListSerializer(DeviceAlarm.serializer()), list))
            .commit()
    }

    companion object {
        private const val KEY = "alarms_json"
    }
}

internal object AlarmScheduler {
    const val ACTION_ALARM_FIRED = "dev.openassist.action.ALARM_FIRED"
    const val EXTRA_ALARM_ID = "alarm_id"

    fun nextTriggerAt(alarm: DeviceAlarm, now: Long = System.currentTimeMillis()): Long {
        val days = alarm.days.filter { it in 1..7 }.toSet()
        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, alarm.hour)
            set(Calendar.MINUTE, alarm.minutes)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (days.isEmpty()) {
            if (calendar.timeInMillis <= now) calendar.add(Calendar.DAY_OF_YEAR, 1)
            return calendar.timeInMillis
        }
        repeat(8) { offset ->
            if (offset > 0) calendar.add(Calendar.DAY_OF_YEAR, 1)
            val candidate = calendar.timeInMillis
            if (calendar.get(Calendar.DAY_OF_WEEK) in days && candidate > now) {
                return candidate
            }
        }
        return calendar.timeInMillis
    }

    fun schedule(context: Context, alarm: DeviceAlarm): Long {
        val next = nextTriggerAt(alarm)
        scheduleAt(context, alarm.id, next)
        return next
    }

    fun scheduleAt(context: Context, alarmId: String, triggerAt: Long): Boolean {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return false
        val pendingIntent = pendingIntent(appContext, alarmId)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !alarmManager.canScheduleExactAlarms()
            ) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
                false
            } else {
                alarmManager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(triggerAt, pendingIntent),
                    pendingIntent
                )
                true
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent
            )
            false
        }
    }

    fun cancel(context: Context, alarmId: String) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(pendingIntent(appContext, alarmId))
    }

    fun rescheduleAll(context: Context) {
        val appContext = context.applicationContext
        val store = DeviceAlarmStore(appContext)
        val now = System.currentTimeMillis()
        for (alarm in store.list()) {
            if (alarm.nextTriggerAt > now) {
                scheduleAt(appContext, alarm.id, alarm.nextTriggerAt)
            } else {
                val next = nextTriggerAt(alarm, now)
                store.add(alarm.copy(nextTriggerAt = next))
                scheduleAt(appContext, alarm.id, next)
            }
        }
    }

    private fun pendingIntent(context: Context, alarmId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            alarmId.hashCode(),
            Intent(context, AlarmReceiver::class.java)
                .setAction(ACTION_ALARM_FIRED)
                .putExtra(EXTRA_ALARM_ID, alarmId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarmId = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) ?: return
        val store = DeviceAlarmStore(context)
        val alarm = store.list().firstOrNull { it.id == alarmId } ?: return
        if (alarm.days.isEmpty()) {
            store.remove(alarmId)
        } else {
            val next = AlarmScheduler.nextTriggerAt(alarm)
            store.add(alarm.copy(nextTriggerAt = next))
            AlarmScheduler.scheduleAt(context, alarm.id, next)
        }
        TimerAlertService.start(
            context = context,
            timerId = alarm.id,
            label = alarm.label.ifBlank { "Alarm" },
            title = "Alarm"
        )
    }
}
