package dev.openassist.core.device

import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import java.time.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.IsoFields
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Built-in MCP server exposing assistant-relevant local context: date, time,
 * timezone, day context, assistant setup mode, and an optional phone-only user
 * profile name. Nothing leaves the device until the model calls a tool.
 */
class ContextMcpServer(
    private val userNameProvider: suspend () -> String? = { null },
    private val clock: Clock = Clock.systemDefaultZone(),
    private val userProfileEnabled: suspend () -> Boolean = { true }
) : McpInProcessServer {
    override val id: String = "context"
    override val name: String = "Context"
    override val description: String =
        "Built-in local context: date, time, timezone, day context, assistant mode, and optional user name."

    override suspend fun listTools(): List<McpTool> {
        val includeUser = userProfileEnabled()
        return buildList {
            add(
                McpTool(
                    name = "get_current_date",
                    title = "Current date",
                    description = "Get today's local date, weekday, month, day, and year.",
                    inputSchemaJson = EMPTY_SCHEMA
                )
            )
            add(
                McpTool(
                    name = "get_current_time",
                    title = "Current time",
                    description = "Get the current local time, 12-hour time, UTC time, and timezone offset.",
                    inputSchemaJson = EMPTY_SCHEMA
                )
            )
            add(
                McpTool(
                    name = "get_timezone",
                    title = "Timezone",
                    description = "Get the device's current timezone ID, display name, abbreviation, and offset.",
                    inputSchemaJson = EMPTY_SCHEMA
                )
            )
            add(
                McpTool(
                    name = "get_day_context",
                    title = "Day context",
                    description = "Get today/tomorrow/yesterday dates, time of day, weekday, weekend status, week number, and day of year.",
                    inputSchemaJson = EMPTY_SCHEMA
                )
            )
            add(
                McpTool(
                    name = "get_assistant_mode",
                    title = "Assistant mode",
                    description = "Get whether OpenAssist is running as a personal phone assistant or a shared Google Home speaker.",
                    inputSchemaJson = EMPTY_SCHEMA
                )
            )
            if (includeUser) {
                add(
                    McpTool(
                        name = "get_user_profile",
                        title = "User profile",
                        description = "Get the user's configured name for personalized replies.",
                        inputSchemaJson = EMPTY_SCHEMA
                    )
                )
            }
            add(
                McpTool(
                    name = "get_all_context",
                    title = "All context",
                    description = if (includeUser) {
                        "Get a combined snapshot of date, time, timezone, day context, assistant mode, and user name."
                    } else {
                        "Get a combined snapshot of date, time, timezone, day context, and assistant mode."
                    },
                    inputSchemaJson = EMPTY_SCHEMA
                )
            )
        }
    }

    override suspend fun callTool(toolName: String, arguments: JsonObject): String =
        when (toolName) {
            "get_current_date" -> currentDate().toString()
            "get_current_time" -> currentTime().toString()
            "get_timezone" -> timezoneInfo().toString()
            "get_day_context" -> dayContext().toString()
            "get_assistant_mode" -> assistantMode().toString()
            "get_user_profile" -> if (userProfileEnabled()) {
                userProfile().toString()
            } else {
                buildJsonObject {
                    put("error", "User profile is only available in phone setup mode")
                }.toString()
            }
            "get_all_context" -> {
                val includeUser = userProfileEnabled()
                val user = if (includeUser) userProfile() else null
                buildJsonObject {
                    put("date", currentDate())
                    put("time", currentTime())
                    put("timezone", timezoneInfo())
                    put("day", dayContext())
                    put("assistant_mode", assistantMode())
                    if (user != null) put("user", user)
                }.toString()
            }
            else -> buildJsonObject { put("error", "Unknown context tool: $toolName") }.toString()
        }

    private fun now(): ZonedDateTime = ZonedDateTime.now(clock)

    private fun currentDate(): JsonObject {
        val now = now()
        val locale = Locale.getDefault()
        return buildJsonObject {
            put("date", now.toLocalDate().toString())
            put("year", now.year)
            put("month", now.monthValue)
            put("month_name", now.month.getDisplayName(TextStyle.FULL, locale))
            put("day", now.dayOfMonth)
            put("day_of_week", now.dayOfWeek.getDisplayName(TextStyle.FULL, locale))
            put("today", now.toLocalDate().toString())
        }
    }

    private fun currentTime(): JsonObject {
        val now = now()
        val locale = Locale.getDefault()
        val localTime = DateTimeFormatter.ofPattern("HH:mm:ss", locale).format(now)
        val twelveHour = DateTimeFormatter.ofPattern("h:mm:ss a", locale).format(now)
        return buildJsonObject {
            put("time_24h", localTime)
            put("time_12h", twelveHour)
            put("datetime_iso", now.toOffsetDateTime().withNano(0).toString())
            put("utc_iso", now.toInstant().toString())
            put("timezone", now.zone.id)
            put("utc_offset", now.offset.id)
        }
    }

    private fun timezoneInfo(): JsonObject {
        val now = now()
        val zone = now.zone
        val locale = Locale.getDefault()
        val abbreviation = DateTimeFormatter.ofPattern("z", locale).format(now)
        return buildJsonObject {
            put("id", zone.id)
            put("display_name", zone.getDisplayName(TextStyle.FULL, locale))
            put("short_name", zone.getDisplayName(TextStyle.SHORT, locale))
            put("abbreviation", abbreviation)
            put("utc_offset", now.offset.id)
            put("daylight_saving", zone.rules.isDaylightSavings(now.toInstant()))
        }
    }

    private fun dayContext(): JsonObject {
        val now = now()
        val locale = Locale.getDefault()
        val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        val yesterday = today.minusDays(1)
        return buildJsonObject {
            put("today", today.toString())
            put("tomorrow", tomorrow.toString())
            put("yesterday", yesterday.toString())
            put("today_weekday", today.dayOfWeek.getDisplayName(TextStyle.FULL, locale))
            put("tomorrow_weekday", tomorrow.dayOfWeek.getDisplayName(TextStyle.FULL, locale))
            put("yesterday_weekday", yesterday.dayOfWeek.getDisplayName(TextStyle.FULL, locale))
            put("is_weekend", now.dayOfWeek.value >= 6)
            put("day_of_year", now.dayOfYear)
            put("week_of_year", now.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
            put("time_of_day", timeOfDay(now.hour))
        }
    }

    private suspend fun assistantMode(): JsonObject {
        val phoneMode = userProfileEnabled()
        return buildJsonObject {
            put("mode", if (phoneMode) "phone" else "home")
            put("is_shared_device", !phoneMode)
            put("personal_name_enabled", phoneMode)
            put(
                "description",
                if (phoneMode) {
                    "Personal phone assistant"
                } else {
                    "Shared Google Home speaker assistant"
                }
            )
        }
    }

    private suspend fun userProfile(): JsonObject {
        val name = userNameProvider()?.trim()?.takeIf { it.isNotEmpty() }
        return buildJsonObject {
            put("configured", name != null)
            put("user_name", name ?: "")
        }
    }

    private fun timeOfDay(hour: Int): String = when (hour) {
        in 5..11 -> "morning"
        in 12..16 -> "afternoon"
        in 17..20 -> "evening"
        else -> "night"
    }

    companion object {
        private const val EMPTY_SCHEMA = """{"type":"object","properties":{}}"""
    }
}
