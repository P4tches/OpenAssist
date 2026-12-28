package dev.openassist.core.device

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

@Serializable
data class DeviceTimer(
    val id: String,
    val label: String = "",
    val endAtMillis: Long
)

class DeviceTimerStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("openassist_device_timers", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun list(): List<DeviceTimer> = decode(prefs.getString(KEY, null)).sortedBy { it.endAtMillis }

    @Synchronized
    fun add(timer: DeviceTimer) {
        val updated = list().filterNot { it.id == timer.id } + timer
        save(updated)
    }

    @Synchronized
    fun remove(id: String): DeviceTimer? {
        val all = list()
        val removed = all.firstOrNull { it.id == id } ?: return null
        save(all.filterNot { it.id == id })
        return removed
    }

    @Synchronized
    fun removeWhere(predicate: (DeviceTimer) -> Boolean): List<DeviceTimer> {
        val all = list()
        val removed = all.filter(predicate)
        if (removed.isNotEmpty()) save(all.filterNot(predicate))
        return removed
    }

    private fun decode(raw: String?): List<DeviceTimer> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(DeviceTimer.serializer()), raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<DeviceTimer>) {
        prefs.edit()
            .putString(
                KEY,
                json.encodeToString(ListSerializer(DeviceTimer.serializer()), list)
            )
            .commit()
    }

    companion object {
        private const val KEY = "timers_json"
    }
}

internal object TimerScheduler {
    const val ACTION_TIMER_FIRED = "dev.openassist.action.TIMER_FIRED"
    const val EXTRA_TIMER_ID = "timer_id"

    fun schedule(context: Context, timer: DeviceTimer): Boolean {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return false
        val pendingIntent = pendingIntent(appContext, timer.id)
        val exact = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !alarmManager.canScheduleExactAlarms()
            ) {
                false
            } else {
                alarmManager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(timer.endAtMillis, null),
                    pendingIntent
                )
                true
            }
        } catch (_: SecurityException) {
            false
        }
        if (!exact) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                timer.endAtMillis,
                pendingIntent
            )
        }
        return exact
    }

    fun cancel(context: Context, timerId: String) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(pendingIntent(appContext, timerId))
    }

    fun rescheduleAll(context: Context) {
        val appContext = context.applicationContext
        val store = DeviceTimerStore(appContext)
        val now = System.currentTimeMillis()
        for (timer in store.list()) {
            if (timer.endAtMillis <= now) {
                store.remove(timer.id)
                TimerAlertService.start(appContext, timer.id, timer.label)
            } else {
                schedule(appContext, timer)
            }
        }
    }

    private fun pendingIntent(context: Context, timerId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            timerId.hashCode(),
            Intent(context, TimerAlarmReceiver::class.java)
                .setAction(ACTION_TIMER_FIRED)
                .putExtra(EXTRA_TIMER_ID, timerId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}

internal object TimerNotifications {
    const val CHANNEL_ID = "openassist_timers"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Timers",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts for OpenAssist timers"
            if (sound != null) setSound(sound, attributes)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 500, 250, 500)
        }
        manager.createNotificationChannel(channel)
    }

    @Suppress("MissingPermission")
    fun notifyFinished(context: Context, timer: DeviceTimer) {
        ensureChannel(context)
        val launchIntent = context.packageManager
            .getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val contentIntent = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                timer.id.hashCode(),
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val label = timer.label.ifBlank { "Timer finished" }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Timer finished")
            .setContentText(label)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
        if (contentIntent != null) builder.setContentIntent(contentIntent)
        runCatching {
            NotificationManagerCompat.from(context).notify(
                timer.id.hashCode(),
                builder.build()
            )
        }
    }

    fun cancel(context: Context, timerId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(timerId.hashCode())
        }
    }
}

class TimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val timerId = intent.getStringExtra(TimerScheduler.EXTRA_TIMER_ID) ?: return
        val store = DeviceTimerStore(context)
        val timer = store.remove(timerId) ?: return
        TimerAlertService.start(context, timer.id, timer.label)
    }
}

class TimerBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        TimerScheduler.rescheduleAll(context)
        AlarmScheduler.rescheduleAll(context)
    }
}

/**
 * Built-in MCP server for in-app alarms and timers.
 *
 * Both alarms and timers are managed entirely by OpenAssist, scheduled with
 * AlarmManager, and fire with a looping alarm alert and full-screen notification.
 */
class AlarmsTimersMcpServer(context: Context) : McpInProcessServer {
    private val appContext = context.applicationContext
    private val store = DeviceTimerStore(appContext)
    private val alarmStore = DeviceAlarmStore(appContext)

    override val id: String = "alarms_timers"
    override val name: String = "Alarms & Timers"
    override val description: String =
        "Built-in alarms and timers managed entirely inside OpenAssist."

    override suspend fun listTools(): List<McpTool> = listOf(
        McpTool(
            name = "set_alarm",
            title = "Set alarm",
            description = "Set an in-app OpenAssist alarm. " +
                "Supports optional label and repeating weekdays (1=Sunday..7=Saturday).",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "hour": {"type": "integer", "description": "Hour in 24-hour format (0-23)"},
                    "minutes": {"type": "integer", "description": "Minute (0-59)"},
                    "label": {"type": "string", "description": "Optional alarm label"},
                    "days": {
                      "type": "array",
                      "items": {"type": "integer"},
                      "description": "Optional repeating weekdays: 1=Sunday, 2=Monday, ... 7=Saturday"
                    },
                    "skip_ui": {"type": "boolean", "description": "Ignored; alarms are handled in-app"}
                  },
                  "required": ["hour", "minutes"]
                }
            """.trimIndent()
        ),
        McpTool(
            name = "show_alarms",
            title = "Show alarms",
            description = "List active in-app OpenAssist alarms with ids, times, repeat days, and next trigger times.",
            inputSchemaJson = """{"type":"object","properties":{}}"""
        ),
        McpTool(
            name = "dismiss_alarm",
            title = "Dismiss alarm",
            description = "Dismiss a ringing alarm alert, or cancel stored alarms. " +
                "mode=next stops a ringing alert or cancels the next alarm; " +
                "mode=time cancels alarms matching hour/minutes/is_pm; mode=all cancels all alarms.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "mode": {"type": "string", "enum": ["next", "time", "all"], "description": "Alarm search mode (default next)"},
                    "hour": {"type": "integer", "description": "Hour for mode=time (0-23)"},
                    "minutes": {"type": "integer", "description": "Minute for mode=time (0-59)"},
                    "is_pm": {"type": "boolean", "description": "AM/PM for mode=time"}
                  }
                }
            """.trimIndent()
        ),
        McpTool(
            name = "set_timer",
            title = "Set timer",
            description = "Set an OpenAssist app timer for duration_seconds. " +
                "An optional name can be provided and is shown in the notification " +
                "and in list_timers/cancel_timer. The timer fires with a high-priority " +
                "notification and alarm sound and can be cancelled.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "duration_seconds": {"type": "integer", "description": "Timer length in seconds (1 to 604800)"},
                    "name": {"type": "string", "description": "Optional timer name, e.g. 'Pasta' or 'Laundry'"}
                  },
                  "required": ["duration_seconds"]
                }
            """.trimIndent()
        ),
        McpTool(
            name = "list_timers",
            title = "List timers",
            description = "List active OpenAssist timers with ids, names and remaining seconds.",
            inputSchemaJson = """{"type":"object","properties":{}}"""
        ),
        McpTool(
            name = "cancel_timer",
            title = "Cancel timer",
            description = "Cancel active OpenAssist timer(s). Specify id, name, or all=true. " +
                "If none are given and exactly one timer is active, cancels it.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "id": {"type": "string", "description": "Timer id from set_timer/list_timers"},
                    "name": {"type": "string", "description": "Cancel timers whose name matches"},
                    "all": {"type": "boolean", "description": "Cancel all active timers"}
                  }
                }
            """.trimIndent()
        )
    )

    override suspend fun callTool(toolName: String, arguments: JsonObject): String =
        when (toolName) {
            "set_alarm" -> setAlarm(arguments)
            "show_alarms" -> showAlarms()
            "dismiss_alarm" -> dismissAlarm(arguments)
            "set_timer" -> setTimer(arguments)
            "list_timers" -> listTimers()
            "cancel_timer" -> cancelTimer(arguments)
            else -> errorJson("Unknown built-in tool: $toolName")
        }

    private suspend fun setAlarm(arguments: JsonObject): String {
        val hour = arguments["hour"]?.jsonPrimitive?.intOrNull
            ?: return errorJson("hour is required")
        val minutes = arguments["minutes"]?.jsonPrimitive?.intOrNull
            ?: return errorJson("minutes is required")
        if (hour !in 0..23) return errorJson("hour must be 0-23")
        if (minutes !in 0..59) return errorJson("minutes must be 0-59")
        val label = arguments["label"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val days = (arguments["days"] as? JsonArray)?.mapNotNull {
            (it as? JsonPrimitive)?.intOrNull ?: it.jsonPrimitive.contentOrNull?.toIntOrNull()
        }.orEmpty()
        if (days.any { it !in CalendarDays.VALID }) {
            return errorJson("days must contain values 1-7 (1=Sunday..7=Saturday)")
        }
        val alarm = DeviceAlarm(
            id = UUID.randomUUID().toString().take(8),
            hour = hour,
            minutes = minutes,
            label = label,
            days = days.distinct().sorted()
        )
        val next = AlarmScheduler.schedule(appContext, alarm)
        val saved = alarm.copy(nextTriggerAt = next)
        alarmStore.add(saved)
        val exact = AlarmScheduler.scheduleAt(appContext, saved.id, next)
        val notifications = NotificationManagerCompat.from(appContext).areNotificationsEnabled()
        val time = String.format(java.util.Locale.US, "%02d:%02d", hour, minutes)
        return buildJsonObject {
            put("ok", true)
            put("id", saved.id)
            put("label", label)
            put("time", time)
            put("days", buildJsonArray { saved.days.forEach { add(JsonPrimitive(it)) } })
            put("next_trigger_at", next)
            put("exact", exact)
            put("notifications_enabled", notifications)
            put(
                "message",
                "Alarm set for $time" +
                    (if (label.isNotBlank()) " ($label)" else "") +
                    (if (days.isNotEmpty()) ", repeating on selected days" else "")
            )
            if (!notifications) {
                put("warning", "Notifications are disabled; enable them so the alarm alert can be shown.")
            }
            if (!exact) {
                put("warning_exact", "Exact alarm access is not granted; the alarm may fire slightly late.")
            }
        }.toString()
    }

    private suspend fun showAlarms(): String {
        val alarms = alarmStore.list()
        return buildJsonObject {
            put("ok", true)
            put("alarms", buildJsonArray {
                alarms.forEach { alarm ->
                    add(buildJsonObject {
                        put("id", alarm.id)
                        put("label", alarm.label)
                        put("hour", alarm.hour)
                        put("minutes", alarm.minutes)
                        put(
                            "time",
                            String.format(java.util.Locale.US, "%02d:%02d", alarm.hour, alarm.minutes)
                        )
                        put("days", buildJsonArray { alarm.days.forEach { add(JsonPrimitive(it)) } })
                        put("next_trigger_at", alarm.nextTriggerAt)
                    })
                }
            })
            put("message", if (alarms.isEmpty()) "No alarms set" else "${alarms.size} alarm(s) set")
        }.toString()
    }

    private suspend fun dismissAlarm(arguments: JsonObject): String {
        val mode = arguments["mode"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "next"
        val ringing = TimerAlertService.activeAlertId != null &&
            TimerAlertService.activeAlertTitle == "Alarm"
        val canceled = mutableListOf<DeviceAlarm>()

        fun cancelAlarm(alarm: DeviceAlarm) {
            alarmStore.remove(alarm.id)
            AlarmScheduler.cancel(appContext, alarm.id)
            canceled += alarm
        }

        when (mode) {
            "next" -> {
                if (ringing) {
                    TimerAlertService.dismiss(appContext)
                } else {
                    alarmStore.list().minByOrNull { it.nextTriggerAt }?.let(::cancelAlarm)
                }
            }
            "all" -> {
                TimerAlertService.dismiss(appContext)
                alarmStore.list().forEach(::cancelAlarm)
            }
            "time" -> {
                val hour = arguments["hour"]?.jsonPrimitive?.intOrNull
                    ?: return errorJson("hour is required for mode=time")
                val minutes = arguments["minutes"]?.jsonPrimitive?.intOrNull
                    ?: return errorJson("minutes is required for mode=time")
                val isPm = arguments["is_pm"]?.jsonPrimitive?.booleanOrNull
                val targetHour = if (isPm != null && hour in 1..12) {
                    when {
                        isPm && hour < 12 -> hour + 12
                        !isPm && hour == 12 -> 0
                        else -> hour
                    }
                } else {
                    hour
                }
                TimerAlertService.dismiss(appContext)
                alarmStore.list()
                    .filter { it.hour == targetHour && it.minutes == minutes }
                    .forEach(::cancelAlarm)
            }
            else -> return errorJson("mode must be next, time, or all")
        }
        if (ringing && mode == "next") {
            return okJson("message" to JsonPrimitive("Dismissed ringing alarm"))
        }
        if (canceled.isEmpty()) {
            return okJson("message" to JsonPrimitive("No matching alarms"))
        }
        return buildJsonObject {
            put("ok", true)
            put("cancelled_count", canceled.size)
            put("cancelled", buildJsonArray {
                canceled.forEach { alarm ->
                    add(buildJsonObject {
                        put("id", alarm.id)
                        put("label", alarm.label)
                        put(
                            "time",
                            String.format(java.util.Locale.US, "%02d:%02d", alarm.hour, alarm.minutes)
                        )
                    })
                }
            })
            put("message", if (canceled.size == 1) "Cancelled alarm" else "Cancelled ${canceled.size} alarms")
        }.toString()
    }

    private suspend fun setTimer(arguments: JsonObject): String {
        val duration = arguments["duration_seconds"]?.jsonPrimitive?.longOrNull
            ?: arguments["duration_seconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: return errorJson("duration_seconds is required")
        if (duration <= 0) return errorJson("duration_seconds must be greater than 0")
        if (duration > 604_800) return errorJson("duration_seconds must be 604800 (7 days) or less")
        val label = timerName(arguments)
        val id = UUID.randomUUID().toString().take(8)
        val endAt = System.currentTimeMillis() + duration * 1000L
        val timer = DeviceTimer(id = id, label = label, endAtMillis = endAt)
        store.add(timer)
        val exact = TimerScheduler.schedule(appContext, timer)
        val notifications = NotificationManagerCompat.from(appContext).areNotificationsEnabled()
        return buildJsonObject {
            put("ok", true)
            put("id", id)
            put("name", label)
            put("duration_seconds", duration)
            put("ends_at", endAt)
            put("exact", exact)
            put("notifications_enabled", notifications)
            put(
                "message",
                "Timer set for ${formatDuration(duration)}" +
                    (if (label.isNotBlank()) " ($label)" else "")
            )
            if (!notifications) {
                put("warning", "Notifications are disabled; enable them so the timer alert can be shown.")
            }
            if (!exact) {
                put("warning_exact", "Exact alarm access is not granted; the timer may fire slightly late.")
            }
        }.toString()
    }

    private suspend fun listTimers(): String {
        val now = System.currentTimeMillis()
        val timers = store.list()
        return buildJsonObject {
            put("ok", true)
            put("timers", buildJsonArray {
                timers.forEach { timer ->
                    add(buildJsonObject {
                        put("id", timer.id)
                        put("name", timer.label)
                        put("remaining_seconds", ((timer.endAtMillis - now).coerceAtLeast(0)) / 1000)
                        put("ends_at", timer.endAtMillis)
                    })
                }
            })
        }.toString()
    }

    private suspend fun cancelTimer(arguments: JsonObject): String {
        val id = arguments["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val label = timerName(arguments)
        val all = arguments["all"]?.jsonPrimitive?.booleanOrNull == true
        val active = store.list()
        if (active.isEmpty()) return errorJson("No active timers")
        val targets = when {
            all -> active
            id.isNotBlank() -> active.filter { it.id == id }
            label.isNotBlank() -> active.filter {
                it.label.equals(label, ignoreCase = true) ||
                    it.label.contains(label, ignoreCase = true)
            }
            active.size == 1 -> active
            else -> return buildJsonObject {
                put("error", "Multiple active timers; specify id, name, or all=true")
                put("timers", buildJsonArray {
                    active.forEach { timer ->
                        add(buildJsonObject {
                            put("id", timer.id)
                            put("name", timer.label)
                        })
                    }
                })
            }.toString()
        }
        if (targets.isEmpty()) return errorJson("No matching active timer")
        val canceled = mutableListOf<DeviceTimer>()
        for (timer in targets) {
            store.remove(timer.id)?.let { canceled += it }
            TimerScheduler.cancel(appContext, timer.id)
            TimerNotifications.cancel(appContext, timer.id)
        }
        return buildJsonObject {
            put("ok", true)
            put("cancelled_count", canceled.size)
            put("cancelled", buildJsonArray {
                canceled.forEach { timer ->
                    add(buildJsonObject {
                        put("id", timer.id)
                        put("name", timer.label)
                    })
                }
            })
            put(
                "message",
                if (canceled.size == 1) "Cancelled timer ${canceled.first().id}" +
                    (if (canceled.first().label.isNotBlank()) " (${canceled.first().label})" else "")
                else "Cancelled ${canceled.size} timers"
            )
        }.toString()
    }

    private fun timerName(arguments: JsonObject): String =
        (arguments["name"]?.jsonPrimitive?.contentOrNull
            ?: arguments["label"]?.jsonPrimitive?.contentOrNull).orEmpty().trim()

    private fun okJson(vararg entries: Pair<String, JsonPrimitive>): String =
        buildJsonObject {
            put("ok", true)
            entries.forEach { (key, value) -> put(key, value) }
        }.toString()

    private fun errorJson(message: String): String =
        buildJsonObject { put("error", message) }.toString()

    private fun formatDuration(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return buildList {
            if (hours > 0) add("${hours}h")
            if (minutes > 0) add("${minutes}m")
            if (secs > 0 || isEmpty()) add("${secs}s")
        }.joinToString(" ")
    }

    private object CalendarDays {
        val VALID = 1..7
    }
}
