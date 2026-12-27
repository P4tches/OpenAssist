package dev.openassist.core.device

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.view.KeyEvent
import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Built-in local device controls. Starts with 10-step media volume. */
class DeviceControlsMcpServer(context: Context) : McpInProcessServer {
    private val appContext = context.applicationContext

    override val id: String = "device_controls"
    override val name: String = "Device Controls"
    override val description: String =
        "Built-in local device controls, including media volume on a 0-10 scale."

    override suspend fun listTools(): List<McpTool> = listOf(
        McpTool(
            name = "get_volume",
            title = "Get volume",
            description = "Get the current media volume on a 0-10 scale.",
            inputSchemaJson = """{"type":"object","properties":{}}"""
        ),
        McpTool(
            name = "set_volume",
            title = "Set volume",
            description = "Set media volume to an absolute 0-10 level. 0 is muted and 10 is maximum.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "level": {
                      "type": "integer",
                      "minimum": 0,
                      "maximum": 10,
                      "description": "Target media volume level from 0 to 10"
                    }
                  },
                  "required": ["level"]
                }
            """.trimIndent()
        ),
        McpTool(
            name = "change_volume",
            title = "Change volume",
            description = "Change media volume by a number of 10-point steps. " +
                "Use positive delta for up (e.g. 2 for 'up two') and negative for down (e.g. -1).",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "delta": {
                      "type": "integer",
                      "description": "Number of volume steps to add or subtract on the 0-10 scale"
                    }
                  },
                  "required": ["delta"]
                }
            """.trimIndent()
        ),
        McpTool(
            name = "media_control",
            title = "Media control",
            description = "Control currently playing media: play, pause, play_pause, next, previous, or stop.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "action": {
                      "type": "string",
                      "enum": ["play", "pause", "play_pause", "next", "previous", "stop"],
                      "description": "Transport control action"
                    }
                  },
                  "required": ["action"]
                }
            """.trimIndent()
        )
    )

    override suspend fun callTool(toolName: String, arguments: JsonObject): String =
        when (toolName) {
            "get_volume" -> getVolume()
            "set_volume" -> setVolume(arguments)
            "change_volume" -> changeVolume(arguments)
            "media_control" -> mediaControl(arguments)
            else -> errorJson("Unknown device controls tool: $toolName")
        }

    private fun getVolume(): String {
        val audio = audioManager() ?: return errorJson("Audio manager unavailable")
        val range = volumeRange(audio) ?: return errorJson("Media volume is not adjustable")
        val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(range.first, range.second)
        val step = toStep(level, range.first, range.second)
        return buildJsonObject {
            put("ok", true)
            put("step", step)
            put("max_step", MAX_STEP)
            put("percent", step * 10)
            put("muted", step == 0)
            put("raw_level", level)
            put("min_level", range.first)
            put("max_level", range.second)
            put("message", "Volume is at $step of $MAX_STEP")
        }.toString()
    }

    private fun setVolume(arguments: JsonObject): String {
        val requested = arguments["level"]?.jsonPrimitive?.intOrNull
            ?: arguments["step"]?.jsonPrimitive?.intOrNull
            ?: return errorJson("level is required (0-10)")
        if (requested !in 0..MAX_STEP) return errorJson("level must be between 0 and $MAX_STEP")
        return applyStep(requested)
    }

    private fun changeVolume(arguments: JsonObject): String {
        val delta = arguments["delta"]?.jsonPrimitive?.intOrNull
            ?: arguments["steps"]?.jsonPrimitive?.intOrNull
            ?: arguments["change"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            ?: return errorJson("delta is required")
        val audio = audioManager() ?: return errorJson("Audio manager unavailable")
        val range = volumeRange(audio) ?: return errorJson("Media volume is not adjustable")
        val currentLevel = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            .coerceIn(range.first, range.second)
        val currentStep = toStep(currentLevel, range.first, range.second)
        val requested = currentStep + delta
        val target = requested.coerceIn(0, MAX_STEP)
        return applyStep(target, requestedStep = requested)
    }

    private fun applyStep(targetStep: Int, requestedStep: Int = targetStep): String {
        val audio = audioManager() ?: return errorJson("Audio manager unavailable")
        val range = volumeRange(audio) ?: return errorJson("Media volume is not adjustable")
        val previousLevel = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            .coerceIn(range.first, range.second)
        val previousStep = toStep(previousLevel, range.first, range.second)
        val targetLevel = toLevel(targetStep, range.first, range.second)
        val error = runCatching {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, targetLevel, 0)
        }.exceptionOrNull()
        if (error != null) {
            return errorJson("Could not set volume: ${error.message ?: "unknown error"}")
        }
        val actualLevel = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            .coerceIn(range.first, range.second)
        val actualStep = toStep(actualLevel, range.first, range.second)
        return buildJsonObject {
            put("ok", true)
            put("previous_step", previousStep)
            put("step", actualStep)
            put("max_step", MAX_STEP)
            put("percent", actualStep * 10)
            put("muted", actualStep == 0)
            put("clamped", actualStep != requestedStep)
            put("raw_level", actualLevel)
            put("message", "Volume set to $actualStep of $MAX_STEP")
        }.toString()
    }

    private fun mediaControl(arguments: JsonObject): String {
        val action = arguments["action"]?.jsonPrimitive?.contentOrNull
            ?.trim()?.lowercase()
            ?: return errorJson("action is required")
        val keyCode = when (action) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play_pause", "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return errorJson(
                "action must be play, pause, play_pause, next, previous, or stop"
            )
        }
        val audio = audioManager() ?: return errorJson("Audio manager unavailable")
        val error = runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }.exceptionOrNull()
        if (error != null) {
            return errorJson("Could not control media: ${error.message ?: "unknown error"}")
        }
        return buildJsonObject {
            put("ok", true)
            put("action", action)
            put("message", "Media action sent: $action")
        }.toString()
    }

    private fun audioManager(): AudioManager? =
        appContext.getSystemService(AudioManager::class.java)

    private fun volumeRange(audio: AudioManager): Pair<Int, Int>? {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return null
        val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)
        } else {
            0
        }.coerceIn(0, max)
        return min to max
    }

    private fun toStep(level: Int, min: Int, max: Int): Int {
        if (max <= min) return 0
        return ((level - min).toDouble() / (max - min) * MAX_STEP)
            .roundToInt()
            .coerceIn(0, MAX_STEP)
    }

    private fun toLevel(step: Int, min: Int, max: Int): Int {
        if (max <= min) return min
        return min + ((step.toDouble() / MAX_STEP) * (max - min))
            .roundToInt()
            .coerceIn(min, max)
    }

    private fun errorJson(message: String): String =
        buildJsonObject { put("error", message) }.toString()

    companion object {
        const val MAX_STEP = 10
    }
}
