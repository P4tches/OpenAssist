package dev.openassist.core.device

import java.util.Calendar
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class AlarmSchedulerTest {
    private lateinit var previousTimeZone: TimeZone

    @Before
    fun setUp() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(previousTimeZone)
    }

    @Test
    fun `one shot alarm uses today when its time is still ahead`() {
        val now = utc(2026, Calendar.MARCH, 10, 8, 0, 30)
        val alarm = DeviceAlarm(hour = 9, minutes = 15)

        assertEquals(
            utc(2026, Calendar.MARCH, 10, 9, 15, 0),
            AlarmScheduler.nextTriggerAt(alarm, now)
        )
    }

    @Test
    fun `one shot alarm rolls to tomorrow when its time passed or equals now`() {
        val passed = DeviceAlarm(hour = 8, minutes = 15)
        val exactNow = utc(2026, Calendar.MARCH, 10, 8, 15, 0)
        val afterExact = utc(2026, Calendar.MARCH, 10, 8, 15, 1)

        assertEquals(
            utc(2026, Calendar.MARCH, 11, 8, 15, 0),
            AlarmScheduler.nextTriggerAt(passed, exactNow)
        )
        assertEquals(
            utc(2026, Calendar.MARCH, 11, 8, 15, 0),
            AlarmScheduler.nextTriggerAt(passed, afterExact)
        )
    }

    @Test
    fun `repeating alarm chooses today or a later selected weekday`() {
        val now = utc(2026, Calendar.MARCH, 10, 8, 0, 0)
        val todayDow = utcCalendar(now).get(Calendar.DAY_OF_WEEK)
        val nextDow = if (todayDow == Calendar.SATURDAY) Calendar.SUNDAY else todayDow + 1

        val laterToday = DeviceAlarm(hour = 9, minutes = 0, days = listOf(todayDow))
        assertEquals(
            utc(2026, Calendar.MARCH, 10, 9, 0, 0),
            AlarmScheduler.nextTriggerAt(laterToday, now)
        )

        val tomorrow = DeviceAlarm(hour = 7, minutes = 30, days = listOf(nextDow))
        assertEquals(
            utc(2026, Calendar.MARCH, 11, 7, 30, 0),
            AlarmScheduler.nextTriggerAt(tomorrow, now)
        )
    }

    @Test
    fun `repeating alarm wraps to next week when todays occurrence passed`() {
        val now = utc(2026, Calendar.MARCH, 10, 8, 0, 0)
        val todayDow = utcCalendar(now).get(Calendar.DAY_OF_WEEK)
        val alarm = DeviceAlarm(hour = 7, minutes = 0, days = listOf(todayDow))

        assertEquals(
            utc(2026, Calendar.MARCH, 17, 7, 0, 0),
            AlarmScheduler.nextTriggerAt(alarm, now)
        )
    }

    @Test
    fun `repeating alarm exactly at its scheduled time waits for the next selected day`() {
        val now = utc(2026, Calendar.MARCH, 10, 8, 0, 0)
        val todayDow = utcCalendar(now).get(Calendar.DAY_OF_WEEK)
        val alarm = DeviceAlarm(hour = 8, minutes = 0, days = listOf(todayDow))

        assertEquals(
            utc(2026, Calendar.MARCH, 17, 8, 0, 0),
            AlarmScheduler.nextTriggerAt(alarm, now)
        )
    }

    @Test
    fun `invalid weekdays are ignored and fall back to one shot`() {
        val now = utc(2026, Calendar.MARCH, 10, 8, 0, 0)
        val alarm = DeviceAlarm(hour = 9, minutes = 0, days = listOf(0, 8))

        assertEquals(
            utc(2026, Calendar.MARCH, 10, 9, 0, 0),
            AlarmScheduler.nextTriggerAt(alarm, now)
        )
    }

    @Test
    fun `next trigger respects daylight saving wall clock changes`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        // 2026-03-08 is the US spring-forward day: 02:00-02:59 does not exist.
        val now = zoned(
            TimeZone.getTimeZone("America/New_York"),
            2026, Calendar.MARCH, 8, 0, 30, 0
        )
        val alarm = DeviceAlarm(hour = 4, minutes = 0)

        val next = AlarmScheduler.nextTriggerAt(alarm, now)
        val expected = utc(2026, Calendar.MARCH, 8, 8, 0, 0) // 04:00 EDT = 08:00 UTC
        assertEquals(expected, next)
        assertEquals(2.5 * 60 * 60 * 1000, (next - now).toDouble(), 0.0)
    }

    private fun utc(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int
    ): Long = zoned(TimeZone.getTimeZone("UTC"), year, month, day, hour, minute, second)

    private fun zoned(
        timeZone: TimeZone,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int
    ): Long = Calendar.getInstance(timeZone).apply {
        clear()
        set(year, month, day, hour, minute, second)
    }.timeInMillis

    private fun utcCalendar(millis: Long): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
}
