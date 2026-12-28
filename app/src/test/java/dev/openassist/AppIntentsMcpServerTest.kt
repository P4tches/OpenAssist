package dev.openassist

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import dev.openassist.core.device.AppIntentsMcpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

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
                ?.contains("query is required") == true
        )
        val mediaUnknownApp = json.parseToJsonElement(
            server.callTool(
                "play_media",
                buildJsonObject {
                    put("app", "NoSuchApp")
                    put("query", "some music")
                }
            )
        ).jsonObject
        assertTrue(
            mediaUnknownApp["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("App not found: NoSuchApp") == true
        )
        val unknownTool = json.parseToJsonElement(
            server.callTool("nope", emptyArgs)
        ).jsonObject
        assertTrue(
            unknownTool["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("Unknown app intents tool") == true
        )
    }

    @Test
    fun `searches launchable apps and sends targeted intents with typed extras`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        shadowPm.addResolveInfoForIntent(
            launcherIntent,
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.example.maps"
                    name = "com.example.maps.MainActivity"
                    applicationInfo = ApplicationInfo().apply {
                        packageName = "com.example.maps"
                        nonLocalizedLabel = "Maps"
                    }
                }
            }
        )
        shadowPm.addPackage("com.example.maps")
        Shadows.shadowOf(app).checkActivities(false)
        Shadows.shadowOf(app).clearNextStartedActivities()
        val server = AppIntentsMcpServer(app)

        val search = json.parseToJsonElement(
            server.callTool("search_apps", buildJsonObject { put("query", "map") })
        ).jsonObject
        assertTrue(search["ok"]?.jsonPrimitive?.booleanOrNull == true)
        val matches = search["apps"]!!.jsonArray
        assertEquals(1, matches.size)
        assertEquals("Maps", matches.single().jsonObject["name"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            "com.example.maps",
            matches.single().jsonObject["package"]?.jsonPrimitive?.contentOrNull
        )

        val sent = json.parseToJsonElement(
            server.callTool(
                "send_app_intent",
                buildJsonObject {
                    put("app", "com.example.maps")
                    put("action", Intent.ACTION_SEND)
                    put("uri", "geo:0,0?q=coffee")
                    put("type", "text/plain")
                    put("extras", buildJsonObject {
                        put("query", "coffee")
                        put("count", 2)
                        put("exact", true)
                    })
                }
            )
        ).jsonObject
        assertTrue(sent["ok"]?.jsonPrimitive?.booleanOrNull == true)
        assertEquals("com.example.maps", sent["package"]?.jsonPrimitive?.contentOrNull)
        val launched = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(launched)
        assertEquals(Intent.ACTION_SEND, launched.action)
        assertEquals("com.example.maps", launched.`package`)
        assertEquals("geo:0,0?q=coffee", launched.dataString)
        assertEquals("text/plain", launched.type)
        assertEquals("coffee", launched.getStringExtra("query"))
        assertEquals(2, launched.getIntExtra("count", -1))
        assertTrue(launched.getBooleanExtra("exact", false))

        val noService = json.parseToJsonElement(
            server.callTool(
                "play_media",
                buildJsonObject {
                    put("app", "com.example.maps")
                    put("query", "some music")
                }
            )
        ).jsonObject
        assertTrue(
            noService["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("No media browser service") == true
        )
        assertFalse(noService.containsKey("ok"))
    }
}
