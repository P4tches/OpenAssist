package dev.openassist

import dev.openassist.core.device.LocationMcpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LocationMcpServerTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val emptyArgs = JsonObject(emptyMap())

    @Test
    fun `lists location tool and denies access without permission`() = runBlocking {
        val server = LocationMcpServer(RuntimeEnvironment.getApplication())
        assertEquals(listOf("get_current_location"), server.listTools().map { it.name })
        val result = json.parseToJsonElement(
            server.callTool("get_current_location", emptyArgs)
        ).jsonObject
        assertTrue(
            result["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("Location permission is not granted") == true
        )
    }

    @Test
    fun `returns error for unknown tool`() = runBlocking {
        val server = LocationMcpServer(RuntimeEnvironment.getApplication())
        val result = json.parseToJsonElement(
            server.callTool("nope", emptyArgs)
        ).jsonObject
        assertTrue(
            result["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("Unknown location tool") == true
        )
    }
}
