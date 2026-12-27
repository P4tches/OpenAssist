package dev.openassist

import dev.openassist.core.device.AppIntentsMcpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AppIntentsMcpServerTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val emptyArgs = JsonObject(emptyMap())

    @Test
    fun `lists app intent tools`() = runBlocking {
        val server = AppIntentsMcpServer(RuntimeEnvironment.getApplication())
        assertEquals(
            listOf("search_apps", "send_app_intent", "play_media"),
            server.listTools().map { it.name }
        )
    }

    @Test
    fun `validates required search and intent parameters`() = runBlocking {
        val server = AppIntentsMcpServer(RuntimeEnvironment.getApplication())
        val search = json.parseToJsonElement(
            server.callTool("search_apps", buildJsonObject { put("query", " ") })
        ).jsonObject
        assertTrue(search["error"]?.jsonPrimitive?.contentOrNull?.contains("query is required") == true)

        val missingApp = json.parseToJsonElement(
            server.callTool("send_app_intent", emptyArgs)
        ).jsonObject
        assertTrue(missingApp["error"]?.jsonPrimitive?.contentOrNull?.contains("app is required") == true)

        val unknownApp = json.parseToJsonElement(
            server.callTool("send_app_intent", buildJsonObject { put("app", "does.not.exist") })
        ).jsonObject
        assertTrue(unknownApp["error"]?.jsonPrimitive?.contentOrNull?.contains("App not found") == true)

        val mediaMissing = json.parseToJsonElement(
            server.callTool("play_media", buildJsonObject { put("app", "NoSuchApp") })
        ).jsonObject
        assertTrue(
            mediaMissing["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("app is required") == true ||
                mediaMissing["error"]?.jsonPrimitive?.contentOrNull
                    ?.contains("query is required") == true ||
                mediaMissing["error"]?.jsonPrimitive?.contentOrNull
                    ?.contains("App not found") == true
        )
        val unknownTool = json.parseToJsonElement(
            server.callTool("nope", emptyArgs)
        ).jsonObject
        assertTrue(
            unknownTool["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("Unknown app intents tool") == true
        )
    }
}
