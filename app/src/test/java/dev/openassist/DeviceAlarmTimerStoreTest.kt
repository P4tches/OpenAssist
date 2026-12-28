package dev.openassist

import android.content.Context
import dev.openassist.core.device.DeviceAlarm
import dev.openassist.core.device.DeviceAlarmStore
import dev.openassist.core.device.DeviceTimer
import dev.openassist.core.device.DeviceTimerStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DeviceAlarmTimerStoreTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearStores() {
        context.getSharedPreferences("openassist_device_alarms", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("openassist_device_timers", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `alarm store persists replaces sorts and removes records`() {
        val store = DeviceAlarmStore(context)
        store.add(DeviceAlarm(id = "late", hour = 7, minutes = 0, nextTriggerAt = 200))
        store.add(DeviceAlarm(id = "early", hour = 6, minutes = 0, nextTriggerAt = 100))
        store.add(DeviceAlarm(id = "late", hour = 8, minutes = 30, label = "Updated", nextTriggerAt = 150))

        assertEquals(listOf("early", "late"), DeviceAlarmStore(context).list().map { it.id })
        val updated = DeviceAlarmStore(context).list().first { it.id == "late" }
        assertEquals(8, updated.hour)
        assertEquals("Updated", updated.label)

        assertEquals("early", store.remove("early")?.id)
        assertNull(store.remove("missing"))
        assertEquals(listOf("late"), store.list().map { it.id })
    }

    @Test
    fun `alarm store ignores corrupt stored json`() {
        context.getSharedPreferences("openassist_device_alarms", Context.MODE_PRIVATE)
            .edit()
            .putString("alarms_json", "{not valid json")
            .commit()

        assertTrue(DeviceAlarmStore(context).list().isEmpty())
    }

    @Test
    fun `timer store persists sorts and removes matching records`() {
        val store = DeviceTimerStore(context)
        store.add(DeviceTimer(id = "late", label = "Late", endAtMillis = 200))
        store.add(DeviceTimer(id = "early", label = "Early", endAtMillis = 100))
        store.add(DeviceTimer(id = "late", label = "Updated", endAtMillis = 150))

        assertEquals(listOf("early", "late"), DeviceTimerStore(context).list().map { it.id })
        assertEquals("Updated", DeviceTimerStore(context).list().first { it.id == "late" }.label)

        val removed = store.removeWhere { it.endAtMillis <= 150 }
        assertEquals(listOf("early", "late"), removed.map { it.id })
        assertTrue(store.list().isEmpty())
        assertTrue(store.removeWhere { true }.isEmpty())
        assertNull(store.remove("missing"))
    }

    @Test
    fun `timer store ignores corrupt stored json`() {
        context.getSharedPreferences("openassist_device_timers", Context.MODE_PRIVATE)
            .edit()
            .putString("timers_json", "[broken")
            .commit()

        assertTrue(DeviceTimerStore(context).list().isEmpty())
    }
}
