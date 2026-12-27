package dev.openassist

import android.content.Context
import dev.openassist.core.device.DeviceControlsMcpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DeviceControlsMcpServerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private val emptyArgs = JsonObject(emptyMap())

    @Test
    fun `lists and applies 10-step media volume controls`() = runBlocking {
        val server = DeviceControlsMcpServer(context)
        assertEquals(
            listOf("get_volume", "set_volume", "change_volume", "media_control"),
            server.listTools().map { it.name }
        )

        val initial = json.parseToJsonElement(
            server.callTool("get_volume", emptyArgs)
        ).jsonObject
        assertTrue((initial["step"]?.jsonPrimitive?.intOrNull ?: -1) in 0..10)

        val muted = json.parseToJsonElement(
            server.callTool("set_volume", buildJsonObject { put("level", 0) })
        ).jsonObject
        assertEquals(0, muted["step"]?.jsonPrimitive?.intOrNull)
        assertTrue(muted["muted"]?.jsonPrimitive?.booleanOrNull ?: false)

        val max = json.parseToJsonElement(
            server.callTool("set_volume", buildJsonObject { put("level", 10) })
        ).jsonObject
        assertEquals(10, max["step"]?.jsonPrimitive?.intOrNull)

        json.parseToJsonElement(
            server.callTool("set_volume", buildJsonObject { put("level", 0) })
        )
        val upTwo = json.parseToJsonElement(
            server.callTool("change_volume", buildJsonObject { put("delta", 2) })
        ).jsonObject
        assertTrue((upTwo["step"]?.jsonPrimitive?.intOrNull ?: 0) > 0)

        val downAll = json.parseToJsonElement(
            server.callTool("change_volume", buildJsonObject { put("delta", -50) })
        ).jsonObject
        assertEquals(0, downAll["step"]?.jsonPrimitive?.intOrNull)

        val upAll = json.parseToJsonElement(
            server.callTool("change_volume", buildJsonObject { put("delta", 50) })
        ).jsonObject
        assertEquals(10, upAll["step"]?.jsonPrimitive?.intOrNull)
        assertTrue(upAll["clamped"]?.jsonPrimitive?.booleanOrNull ?: false)

        listOf("play", "pause", "play_pause", "next", "previous", "stop").forEach { action ->
            val result = json.parseToJsonElement(
                server.callTool("media_control", buildJsonObject { put("action", action) })
            ).jsonObject
            assertTrue(result["ok"]?.jsonPrimitive?.booleanOrNull ?: false)
            assertEquals(action, result["action"]?.jsonPrimitive?.contentOrNull)
        }
    }

    @Test
    fun `rejects invalid levels and unknown tools`() = runBlocking {
        val server = DeviceControlsMcpServer(context)
        val invalid = json.parseToJsonElement(
            server.callTool("set_volume", buildJsonObject { put("level", 11) })
        ).jsonObject
        assertTrue(
            invalid["error"]?.jsonPrimitive?.contentOrNull?.contains("0 and 10") == true
        )
        val badMedia = json.parseToJsonElement(
            server.callTool("media_control", buildJsonObject { put("action", "rewind") })
        ).jsonObject
        assertTrue(
            badMedia["error"]?.jsonPrimitive?.contentOrNull?.contains("action must be") == true
        )
        val unknown = json.parseToJsonElement(
            server.callTool("nope", emptyArgs)
        ).jsonObject
        assertTrue(
            unknown["error"]?.jsonPrimitive?.contentOrNull?.contains("Unknown device controls tool") == true
        )
        assertFalse(server.listTools().isEmpty())
    }
}
