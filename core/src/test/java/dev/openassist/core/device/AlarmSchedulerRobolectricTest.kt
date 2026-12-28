package dev.openassist.core.device

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlarmSchedulerRobolectricTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val alarmManager: AlarmManager
        get() = context.getSystemService(AlarmManager::class.java)

    @Before
    fun setUp() {
        context.getSharedPreferences("openassist_device_alarms", Context.MODE_PRIVATE)
            .edit().clear().commit()
        ShadowAlarmManager.reset()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context as Application).clearStartedServices()
    }

    @Test
    fun `scheduleAt uses an exact alarm clock and cancel removes it`() {
        val trigger = System.currentTimeMillis() + 60_000
        assertTrue(AlarmScheduler.scheduleAt(context, "a1", trigger))

        val scheduled = shadowOf(alarmManager).scheduledAlarms.single()
        assertEquals(trigger, scheduled.triggerAtTime)
        assertNotNull(scheduled.alarmClockInfo)
        assertEquals(trigger, scheduled.alarmClockInfo!!.triggerTime)
        val intent = shadowOf(scheduled.operation).savedIntent
        assertEquals(AlarmScheduler.ACTION_ALARM_FIRED, intent.action)
        assertEquals("a1", intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID))

        AlarmScheduler.cancel(context, "a1")
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
    }

    @Test
    fun `scheduleAt falls back to an allow-while-idle alarm without exact-alarm permission`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(alarmManager.canScheduleExactAlarms())
        val trigger = System.currentTimeMillis() + 60_000
        assertFalse(AlarmScheduler.scheduleAt(context, "a2", trigger))

        val scheduled = shadowOf(alarmManager).scheduledAlarms.single()
        assertEquals(trigger, scheduled.triggerAtTime)
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled.type)
        assertTrue(scheduled.allowWhileIdle)
        assertNull(scheduled.alarmClockInfo)
    }

    @Test
    fun `rescheduleAll keeps future alarms and recomputes stale ones`() {
        val now = System.currentTimeMillis()
        val futureTrigger = now + 3_600_000
        val calendar = Calendar.getInstance()
        val nextMinuteHour = calendar.get(Calendar.HOUR_OF_DAY)
        val nextMinute = (calendar.get(Calendar.MINUTE) + 2) % 60
        val store = DeviceAlarmStore(context)
        store.add(DeviceAlarm(id = "future", hour = 7, minutes = 0, nextTriggerAt = futureTrigger))
        store.add(
            DeviceAlarm(
                id = "stale",
                hour = nextMinuteHour,
                minutes = nextMinute,
                nextTriggerAt = now - 10_000
            )
        )

        AlarmScheduler.rescheduleAll(context)

        val byId = store.list().associateBy { it.id }
        assertEquals(futureTrigger, byId.getValue("future").nextTriggerAt)
        assertTrue(byId.getValue("stale").nextTriggerAt > now)
        val scheduledTriggers = shadowOf(alarmManager).scheduledAlarms.map { it.triggerAtTime }.toSet()
        assertEquals(setOf(futureTrigger, byId.getValue("stale").nextTriggerAt), scheduledTriggers)
    }

    @Test
    fun `alarm receiver removes one-shot alarms and reschedules repeating alarms`() {
        val store = DeviceAlarmStore(context)
        store.add(DeviceAlarm(id = "once", hour = 7, minutes = 0, label = "Wake", nextTriggerAt = 1))
        store.add(
            DeviceAlarm(
                id = "repeat",
                hour = 8,
                minutes = 30,
                days = listOf(1, 2, 3, 4, 5, 6, 7),
                nextTriggerAt = 2
            )
        )
        val receiver = AlarmReceiver()

        receiver.onReceive(
            context,
            Intent().putExtra(AlarmScheduler.EXTRA_ALARM_ID, "once")
        )
        assertNull(store.list().firstOrNull { it.id == "once" })
        val firstAlert = shadowOf(context as Application).nextStartedService
        assertEquals(TimerAlertService.ACTION_START, firstAlert?.action)
        assertEquals("once", firstAlert?.getStringExtra(TimerAlertService.EXTRA_TIMER_ID))
        assertEquals("Wake", firstAlert?.getStringExtra(TimerAlertService.EXTRA_LABEL))
        assertEquals("Alarm", firstAlert?.getStringExtra(TimerAlertService.EXTRA_TITLE))

        receiver.onReceive(
            context,
            Intent().putExtra(AlarmScheduler.EXTRA_ALARM_ID, "repeat")
        )
        val remaining = store.list().single()
        assertEquals("repeat", remaining.id)
        assertTrue(remaining.nextTriggerAt > System.currentTimeMillis())
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)
        val secondAlert = shadowOf(context as Application).nextStartedService
        assertEquals("repeat", secondAlert?.getStringExtra(TimerAlertService.EXTRA_TIMER_ID))
        assertEquals("Alarm", secondAlert?.getStringExtra(TimerAlertService.EXTRA_LABEL))
    }
}
