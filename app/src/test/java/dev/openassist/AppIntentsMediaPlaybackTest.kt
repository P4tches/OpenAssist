package dev.openassist

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.os.Bundle
import android.os.Looper
import android.service.media.MediaBrowserService
import dev.openassist.core.device.AppIntentsMcpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AppIntentsMediaPlaybackTest {
    class TestMediaBrowserService : MediaBrowserService() {
        private lateinit var session: MediaSession

        override fun onCreate() {
            super.onCreate()
            session = MediaSession(this, "openassist-test")
            setSessionToken(session.sessionToken)
        }

        override fun onGetRoot(
            clientPackageName: String,
            clientUid: Int,
            rootHints: Bundle?
        ): BrowserRoot = BrowserRoot("root", null)

        override fun onLoadChildren(
            parentId: String,
            result: Result<List<MediaBrowser.MediaItem>>
        ) = result.sendResult(emptyList())

        override fun onDestroy() {
            session.release()
            super.onDestroy()
        }
    }

    @Test
    fun `play_media connects to the media browser service and requests search playback`() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Application
        val shadowPm = shadowOf(app.packageManager)
        shadowPm.addPackage("com.example.music")
        val component = ComponentName("com.example.music", TestMediaBrowserService::class.java.name)
        shadowPm.addResolveInfoForIntent(
            Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage("com.example.music"),
            ResolveInfo().apply {
                serviceInfo = ServiceInfo().apply {
                    packageName = "com.example.music"
                    name = TestMediaBrowserService::class.java.name
                    applicationInfo = ApplicationInfo().apply { packageName = "com.example.music" }
                }
            }
        )
        val controller = Robolectric.buildService(TestMediaBrowserService::class.java).create()
        val service = controller.get()
        val binder = service.onBind(Intent(MediaBrowserService.SERVICE_INTERFACE))
        val shadowApp = shadowOf(app)
        shadowApp.setBindServiceCallsOnServiceConnectedDirectly(true)
        shadowApp.setComponentNameAndServiceForBindService(component, binder)
        try {
            val server = AppIntentsMcpServer(app)
            val deferred = async(Dispatchers.IO) {
                server.callTool(
                    "play_media",
                    buildJsonObject {
                        put("app", "com.example.music")
                        put("query", "Christmas music")
                    }
                )
            }
            val deadline = System.currentTimeMillis() + 4_000
            while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            val result = Json.parseToJsonElement(deferred.await()).jsonObject
            assertTrue(result["ok"]?.jsonPrimitive?.booleanOrNull == true)
            assertEquals("com.example.music", result["package"]?.jsonPrimitive?.contentOrNull)
            assertEquals("Christmas music", result["query"]?.jsonPrimitive?.contentOrNull)
        } finally {
            controller.destroy()
        }
    }
}
