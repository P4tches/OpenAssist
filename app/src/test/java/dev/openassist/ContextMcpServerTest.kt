package dev.openassist

import dev.openassist.core.device.ContextMcpServer
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextMcpServerTest {
    private val clock = Clock.fixed(
        Instant.parse("2026-01-15T14:05:30Z"),
        ZoneId.of("America/New_York")
    )
    private val json = Json { ignoreUnknownKeys = true }
    private val emptyArgs = JsonObject(emptyMap())

    @Test
    fun `lists context tools and returns deterministic date time timezone and user`() = runBlocking {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val server = ContextMcpServer(
                userNameProvider = { "Alex" },
                clock = clock
            )
            assertEquals(
                listOf(
                    "get_current_date",
                    "get_current_time",
                    "get_timezone",
                    "get_day_context",
                    "get_assistant_mode",
                    "get_user_profile",
                    "get_all_context"
                ),
                server.listTools().map { it.name }
            )

            val date = json.parseToJsonElement(
                server.callTool("get_current_date", emptyArgs)
            ).jsonObject
            assertEquals("2026-01-15", date["date"]?.jsonPrimitive?.contentOrNull)
            assertEquals("Thursday", date["day_of_week"]?.jsonPrimitive?.contentOrNull)
            assertEquals(2026, date["year"]?.jsonPrimitive?.contentOrNull?.toInt())

            val time = json.parseToJsonElement(
                server.callTool("get_current_time", emptyArgs)
            ).jsonObject
            assertEquals("09:05:30", time["time_24h"]?.jsonPrimitive?.contentOrNull)
            assertEquals("9:05:30 AM", time["time_12h"]?.jsonPrimitive?.contentOrNull)
            assertEquals("-05:00", time["utc_offset"]?.jsonPrimitive?.contentOrNull)
            assertEquals("America/New_York", time["timezone"]?.jsonPrimitive?.contentOrNull)
            assertEquals(
                "2026-01-15T14:05:30Z",
                time["utc_iso"]?.jsonPrimitive?.contentOrNull
            )

            val timezone = json.parseToJsonElement(
                server.callTool("get_timezone", emptyArgs)
            ).jsonObject
            assertEquals("America/New_York", timezone["id"]?.jsonPrimitive?.contentOrNull)
            assertEquals("-05:00", timezone["utc_offset"]?.jsonPrimitive?.contentOrNull)
            assertFalse(timezone["daylight_saving"]?.jsonPrimitive?.booleanOrNull ?: true)

            val day = json.parseToJsonElement(
                server.callTool("get_day_context", emptyArgs)
            ).jsonObject
            assertEquals("2026-01-15", day["today"]?.jsonPrimitive?.contentOrNull)
            assertEquals("2026-01-16", day["tomorrow"]?.jsonPrimitive?.contentOrNull)
            assertEquals("2026-01-14", day["yesterday"]?.jsonPrimitive?.contentOrNull)
            assertEquals("Thursday", day["today_weekday"]?.jsonPrimitive?.contentOrNull)
            assertEquals("Friday", day["tomorrow_weekday"]?.jsonPrimitive?.contentOrNull)
            assertEquals("morning", day["time_of_day"]?.jsonPrimitive?.contentOrNull)
            assertFalse(day["is_weekend"]?.jsonPrimitive?.booleanOrNull ?: true)

            val mode = json.parseToJsonElement(
                server.callTool("get_assistant_mode", emptyArgs)
            ).jsonObject
            assertEquals("phone", mode["mode"]?.jsonPrimitive?.contentOrNull)
            assertFalse(mode["is_shared_device"]?.jsonPrimitive?.booleanOrNull ?: true)
            assertTrue(mode["personal_name_enabled"]?.jsonPrimitive?.booleanOrNull ?: false)

            val user = json.parseToJsonElement(
                server.callTool("get_user_profile", emptyArgs)
            ).jsonObject
            assertTrue(user["configured"]?.jsonPrimitive?.booleanOrNull ?: false)
            assertEquals("Alex", user["user_name"]?.jsonPrimitive?.contentOrNull)

            val all = json.parseToJsonElement(
                server.callTool("get_all_context", emptyArgs)
            ).jsonObject
            assertTrue(all.containsKey("date"))
            assertTrue(all.containsKey("time"))
            assertTrue(all.containsKey("timezone"))
            assertTrue(all.containsKey("day"))
            assertTrue(all.containsKey("assistant_mode"))
            assertTrue(all.containsKey("user"))
            assertFalse(all.containsKey("device"))
            assertEquals(
                "Alex",
                all["user"]?.jsonObject?.get("user_name")?.jsonPrimitive?.contentOrNull
            )
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun `user profile tool is hidden and omitted when disabled for home mode`() = runBlocking {
        val server = ContextMcpServer(
            userNameProvider = { "Alex" },
            clock = clock,
            userProfileEnabled = { false }
        )
        val toolNames = server.listTools().map { it.name }
        assertFalse(toolNames.contains("get_user_profile"))
        assertTrue(toolNames.contains("get_current_date"))
        assertTrue(toolNames.contains("get_all_context"))

        val profile = json.parseToJsonElement(
            server.callTool("get_user_profile", emptyArgs)
        ).jsonObject
        assertTrue(
            profile["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("phone setup mode") == true
        )

        val all = json.parseToJsonElement(
            server.callTool("get_all_context", emptyArgs)
        ).jsonObject
        assertFalse(all.containsKey("user"))
        assertTrue(all.containsKey("date"))
        assertTrue(all.containsKey("day"))
        val mode = json.parseToJsonElement(
            server.callTool("get_assistant_mode", emptyArgs)
        ).jsonObject
        assertEquals("home", mode["mode"]?.jsonPrimitive?.contentOrNull)
        assertTrue(mode["is_shared_device"]?.jsonPrimitive?.booleanOrNull ?: false)
    }

    @Test
    fun `unset user name is reported and unknown tool returns an error`() = runBlocking {
        val server = ContextMcpServer(
            userNameProvider = { null },
            clock = clock
        )
        val user = json.parseToJsonElement(
            server.callTool("get_user_profile", emptyArgs)
        ).jsonObject
        assertFalse(user["configured"]?.jsonPrimitive?.booleanOrNull ?: true)
        assertEquals("", user["user_name"]?.jsonPrimitive?.contentOrNull)

        val unknown = json.parseToJsonElement(
            server.callTool("not_a_tool", emptyArgs)
        ).jsonObject
        assertTrue(
            unknown["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("Unknown context tool") == true
        )
    }
}
