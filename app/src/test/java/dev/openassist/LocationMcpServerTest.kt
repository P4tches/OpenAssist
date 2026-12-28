package dev.openassist

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import dev.openassist.core.device.LocationMcpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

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
    fun `reports disabled location services when permission is granted but no provider is enabled`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val shadowManager = Shadows.shadowOf(manager)
        shadowManager.setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        shadowManager.setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)

        val server = LocationMcpServer(app)
        val result = json.parseToJsonElement(
            server.callTool("get_current_location", emptyArgs)
        ).jsonObject
        assertTrue(
            result["error"]?.jsonPrimitive?.contentOrNull
                ?.contains("Location services are disabled") == true
        )
    }

    @Test
    fun `returns fresh location coordinates when permission and provider are available`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val shadowManager = Shadows.shadowOf(manager)
        shadowManager.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowManager.setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
        val now = System.currentTimeMillis()
        val location = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = 37.422
            longitude = -122.084
            accuracy = 12.5f
            time = now
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        shadowManager.setLastKnownLocation(LocationManager.GPS_PROVIDER, location)

        val server = LocationMcpServer(app)
        val deferred = async(Dispatchers.IO) {
            server.callTool("get_current_location", emptyArgs)
        }
        val deadline = System.currentTimeMillis() + 2_500
        while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        val result = json.parseToJsonElement(deferred.await()).jsonObject
        assertTrue(result["ok"]?.jsonPrimitive?.booleanOrNull == true)
        assertEquals("current", result["source"]?.jsonPrimitive?.contentOrNull)
        assertEquals(37.422, result["latitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0, 1e-6)
        assertEquals(-122.084, result["longitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0, 1e-6)
        assertEquals(12.5, result["accuracy_m"]?.jsonPrimitive?.doubleOrNull ?: 0.0, 1e-6)
        assertEquals(LocationManager.GPS_PROVIDER, result["provider"]?.jsonPrimitive?.contentOrNull)
        assertEquals(now, result["timestamp_ms"]?.jsonPrimitive?.longOrNull)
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
