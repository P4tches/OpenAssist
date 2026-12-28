package dev.openassist

import android.content.Context
import dev.openassist.core.device.AlarmsTimersMcpServer
import dev.openassist.core.device.DeviceAlarm
import dev.openassist.core.device.DeviceAlarmStore
import dev.openassist.core.device.DeviceTimer
import dev.openassist.core.device.DeviceTimerStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AlarmsTimersMcpServerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun clearStores() {
        context.getSharedPreferences("openassist_device_alarms", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("openassist_device_timers", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `lists all built-in alarm and timer tools`() = runBlocking {
        val server = AlarmsTimersMcpServer(context)
        assertEquals(
            listOf(
                "set_alarm",
                "show_alarms",
                "dismiss_alarm",
                "set_timer",
                "list_timers",
                "cancel_timer"
            ),
            server.listTools().map { it.name }
        )
    }

    @Test
    fun `set alarm validates input and stores a repeating alarm`() = runBlocking {
        val server = AlarmsTimersMcpServer(context)

        assertTrue(error(server, "set_alarm", buildJsonObject { put("minutes", 30) })
            .contains("hour is required"))
        assertTrue(error(server, "set_alarm", buildJsonObject {
            put("hour", 7)
            put("minutes", 60)
        }).contains("minutes must be 0-59"))
        assertTrue(error(server, "set_alarm", buildJsonObject {
            put("hour", 24)
            put("minutes", 0)
        }).contains("hour must be 0-23"))
        assertTrue(error(server, "set_alarm", buildJsonObject {
            put("hour", 7)
            put("minutes", 0)
            put("days", buildJsonArray { add(JsonPrimitive(8)) })
        }).contains("days must contain values 1-7"))

        val before = System.currentTimeMillis()
        val result = parse(server.callTool("set_alarm", buildJsonObject {
            put("hour", 7)
            put("minutes", 30)
            put("label", "  Wake up  ")
            put("days", buildJsonArray {
                add(JsonPrimitive(5))
                add(JsonPrimitive(2))
                add(JsonPrimitive(2))
            })
        }))
        assertTrue(result["ok"]?.jsonPrimitive?.booleanOrNull == true)
        val alarmId = result["id"]?.jsonPrimitive?.contentOrNull
        assertNotNull(alarmId)
        assertEquals("Wake up", result["label"]?.jsonPrimitive?.contentOrNull)
        assertEquals("07:30", result["time"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            listOf(2, 5),
            result["days"]!!.jsonArray.map { it.jsonPrimitive.intOrNull }
        )
        assertTrue((result["next_trigger_at"]?.jsonPrimitive?.longOrNull ?: 0) > before)

        val stored = DeviceAlarmStore(context).list().single()
        assertEquals(alarmId, stored.id)
        assertEquals(listOf(2, 5), stored.days)
        assertEquals("Wake up", stored.label)

        val shown = parse(server.callTool("show_alarms", JsonObject(emptyMap())))
        assertTrue(shown["ok"]?.jsonPrimitive?.booleanOrNull == true)
        val shownAlarm = shown["alarms"]!!.jsonArray.single().jsonObject
        assertEquals(alarmId, shownAlarm["id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("07:30", shownAlarm["time"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            listOf(2, 5),
            shownAlarm["days"]!!.jsonArray.map { it.jsonPrimitive.intOrNull }
        )
    }

    @Test
    fun `dismiss alarm cancels next by trigger time and converts 12-hour times`() = runBlocking {
        val server = AlarmsTimersMcpServer(context)
        val now = System.currentTimeMillis()
        val store = DeviceAlarmStore(context)
        store.add(DeviceAlarm(id = "a1", hour = 7, minutes = 30, label = "Breakfast", nextTriggerAt = now + 300_000))
        store.add(DeviceAlarm(id = "a2", hour = 7, minutes = 30, label = "Work", nextTriggerAt = now + 100_000))
        store.add(DeviceAlarm(id = "a3", hour = 19, minutes = 45, label = "Dinner", nextTriggerAt = now + 200_000))
        store.add(DeviceAlarm(id = "midnight", hour = 0, minutes = 15, label = "Midnight", nextTriggerAt = now + 400_000))
        store.add(DeviceAlarm(id = "noon", hour = 12, minutes = 15, label = "Noon", nextTriggerAt = now + 500_000))

        val next = parse(server.callTool("dismiss_alarm", buildJsonObject { put("mode", "next") }))
        assertEquals(1, next["cancelled_count"]?.jsonPrimitive?.intOrNull)
        assertEquals(
            "a2",
            next["cancelled"]!!.jsonArray.single().jsonObject["id"]?.jsonPrimitive?.contentOrNull
        )
        assertFalse(store.list().any { it.id == "a2" })

        // 7:30 PM must not match the 07:30 alarms.
        val pmNoMatch = parse(server.callTool("dismiss_alarm", buildJsonObject {
            put("mode", "time")
            put("hour", 7)
            put("minutes", 30)
            put("is_pm", true)
        }))
        assertEquals("No matching alarms", pmNoMatch["message"]?.jsonPrimitive?.contentOrNull)
        assertTrue(store.list().any { it.id == "a1" })

        val amMatch = parse(server.callTool("dismiss_alarm", buildJsonObject {
            put("mode", "time")
            put("hour", 7)
            put("minutes", 30)
            put("is_pm", false)
        }))
        assertEquals(1, amMatch["cancelled_count"]?.jsonPrimitive?.intOrNull)
        assertFalse(store.list().any { it.id == "a1" })

        // 12 AM is hour 0; 12 PM is hour 12.
        server.callTool("dismiss_alarm", buildJsonObject {
            put("mode", "time")
            put("hour", 12)
            put("minutes", 15)
            put("is_pm", false)
        })
        assertFalse(store.list().any { it.id == "midnight" })
        assertTrue(store.list().any { it.id == "noon" })

        server.callTool("dismiss_alarm", buildJsonObject {
            put("mode", "time")
            put("hour", 12)
            put("minutes", 15)
            put("is_pm", true)
        })
        assertFalse(store.list().any { it.id == "noon" })
        assertTrue(store.list().any { it.id == "a3" })

        val all = parse(server.callTool("dismiss_alarm", buildJsonObject { put("mode", "all") }))
        assertEquals(1, all["cancelled_count"]?.jsonPrimitive?.intOrNull)
        assertTrue(store.list().isEmpty())

        assertTrue(error(server, "dismiss_alarm", buildJsonObject { put("mode", "later") })
            .contains("mode must be next, time, or all"))
        assertTrue(error(server, "dismiss_alarm", buildJsonObject { put("mode", "time") })
            .contains("hour is required"))
    }

    @Test
    fun `set timer validates duration and stores named timers`() = runBlocking {
        val server = AlarmsTimersMcpServer(context)

        assertTrue(error(server, "set_timer", JsonObject(emptyMap()))
            .contains("duration_seconds is required"))
        assertTrue(error(server, "set_timer", buildJsonObject { put("duration_seconds", 0) })
            .contains("greater than 0"))
        assertTrue(error(server, "set_timer", buildJsonObject { put("duration_seconds", -5) })
            .contains("greater than 0"))
        assertTrue(error(server, "set_timer", buildJsonObject { put("duration_seconds", 604801) })
            .contains("604800"))

        val before = System.currentTimeMillis()
        val result = parse(server.callTool("set_timer", buildJsonObject {
            put("duration_seconds", 600)
            put("name", "  Pasta  ")
        }))
        val after = System.currentTimeMillis()
        assertTrue(result["ok"]?.jsonPrimitive?.booleanOrNull == true)
        val timerId = result["id"]?.jsonPrimitive?.contentOrNull
        assertNotNull(timerId)
        assertEquals("Pasta", result["name"]?.jsonPrimitive?.contentOrNull)
        assertEquals(600, result["duration_seconds"]?.jsonPrimitive?.intOrNull)
        val endsAt = result["ends_at"]?.jsonPrimitive?.longOrNull ?: 0
        assertTrue(endsAt in before + 600_000..after + 600_000)
        assertTrue(result["message"]?.jsonPrimitive?.contentOrNull?.contains("10m") == true)

        val stored = DeviceTimerStore(context).list().single()
        assertEquals(timerId, stored.id)
        assertEquals("Pasta", stored.label)
        assertEquals(endsAt, stored.endAtMillis)

        val listed = parse(server.callTool("list_timers", JsonObject(emptyMap())))
        val timer = listed["timers"]!!.jsonArray.single().jsonObject
        assertEquals(timerId, timer["id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Pasta", timer["name"]?.jsonPrimitive?.contentOrNull)
        assertTrue((timer["remaining_seconds"]?.jsonPrimitive?.longOrNull ?: 0) in 598..600)

        val max = parse(server.callTool("set_timer", buildJsonObject {
            put("duration_seconds", 604800)
            put("label", "One week")
        }))
        assertTrue(max["ok"]?.jsonPrimitive?.booleanOrNull == true)
        assertEquals("One week", max["name"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `cancel timer handles records by name id all and ambiguous calls`() = runBlocking {
        val server = AlarmsTimersMcpServer(context)
        assertTrue(error(server, "cancel_timer", JsonObject(emptyMap()))
            .contains("No active timers"))

        val now = System.currentTimeMillis()
        val store = DeviceTimerStore(context)
        store.add(DeviceTimer(id = "pasta", label = "Pasta", endAtMillis = now + 60_000))
        store.add(DeviceTimer(id = "laundry", label = "Laundry", endAtMillis = now + 120_000))

        val ambiguous = parse(server.callTool("cancel_timer", JsonObject(emptyMap())))
        assertTrue(ambiguous["error"]?.jsonPrimitive?.contentOrNull?.contains("Multiple active timers") == true)
        assertEquals(2, ambiguous["timers"]!!.jsonArray.size)

        val byName = parse(server.callTool("cancel_timer", buildJsonObject { put("name", "pasta") }))
        assertEquals(1, byName["cancelled_count"]?.jsonPrimitive?.intOrNull)
        assertEquals(
            "pasta",
            byName["cancelled"]!!.jsonArray.single().jsonObject["id"]?.jsonPrimitive?.contentOrNull
        )
        assertEquals(listOf("laundry"), store.list().map { it.id })

        val unknown = parse(server.callTool("cancel_timer", buildJsonObject { put("id", "nope") }))
        assertTrue(unknown["error"]?.jsonPrimitive?.contentOrNull?.contains("No matching active timer") == true)

        val byId = parse(server.callTool("cancel_timer", buildJsonObject { put("id", "laundry") }))
        assertEquals(1, byId["cancelled_count"]?.jsonPrimitive?.intOrNull)
        assertTrue(store.list().isEmpty())

        store.add(DeviceTimer(id = "single", label = "Single", endAtMillis = now + 60_000))
        val implicit = parse(server.callTool("cancel_timer", JsonObject(emptyMap())))
        assertEquals(1, implicit["cancelled_count"]?.jsonPrimitive?.intOrNull)
        assertTrue(store.list().isEmpty())

        store.add(DeviceTimer(id = "one", label = "One", endAtMillis = now + 60_000))
        store.add(DeviceTimer(id = "two", label = "Two", endAtMillis = now + 120_000))
        val all = parse(server.callTool("cancel_timer", buildJsonObject { put("all", true) }))
        assertEquals(2, all["cancelled_count"]?.jsonPrimitive?.intOrNull)
        assertTrue(store.list().isEmpty())
    }

    private suspend fun error(
        server: AlarmsTimersMcpServer,
        tool: String,
        arguments: JsonObject
    ): String = parse(server.callTool(tool, arguments))
        .get("error")
        ?.jsonPrimitive
        ?.contentOrNull
        .orEmpty()

    private fun parse(raw: String): JsonObject =
        json.parseToJsonElement(raw).jsonObject
}
