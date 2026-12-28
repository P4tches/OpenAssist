package dev.openassist.core.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Opt-in built-in MCP server exposing device location. Disabled by default and
 * only reports a location after the user grants location permission and enables
 * the server.
 */
class LocationMcpServer(context: Context) : McpInProcessServer {
    private val appContext = context.applicationContext

    override val id: String = "location"
    override val name: String = "Location"
    override val description: String =
        "Opt-in current/last-known location access. Disabled by default and requires location permission."

    override suspend fun listTools(): List<McpTool> = listOf(
        McpTool(
            name = "get_current_location",
            title = "Current location",
            description = "Get the device's current or last-known latitude, longitude, accuracy, provider, and age.",
            inputSchemaJson = """{"type":"object","properties":{}}"""
        )
    )

    @Suppress("MissingPermission")
    override suspend fun callTool(toolName: String, arguments: JsonObject): String {
        if (toolName != "get_current_location") {
            return errorJson("Unknown location tool: $toolName")
        }
        if (!hasLocationPermission()) {
            return errorJson("Location permission is not granted")
        }
        val manager = appContext.getSystemService(LocationManager::class.java)
            ?: return errorJson("Location manager unavailable")
        val providers = enabledProviders(manager)
        if (providers.isEmpty()) {
            return errorJson("Location services are disabled or no provider is available")
        }

        var fresh: Location? = null
        for (provider in providers) {
            fresh = requestCurrentLocation(manager, provider, REQUEST_TIMEOUT_MS)
            if (fresh != null) break
        }
        val location = fresh ?: providers
            .mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }
            .maxByOrNull { it.time }
            ?: return errorJson("Location unavailable")

        val ageSeconds = ((System.currentTimeMillis() - location.time).coerceAtLeast(0)) / 1000
        return buildJsonObject {
            put("ok", true)
            put("source", if (fresh != null) "current" else "last_known")
            put("latitude", location.latitude)
            put("longitude", location.longitude)
            put("accuracy_m", location.accuracy.toDouble())
            put("provider", location.provider.orEmpty())
            put("timestamp_ms", location.time)
            put("age_seconds", ageSeconds)
            put("message", "Location available")
        }.toString()
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun enabledProviders(manager: LocationManager): List<String> {
        val fine = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return buildList {
            if (coarse || fine) {
                if (runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
                    add(LocationManager.NETWORK_PROVIDER)
                }
            }
            if (fine) {
                if (runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                    add(LocationManager.GPS_PROVIDER)
                }
            }
        }
    }

    @Suppress("MissingPermission")
    private suspend fun requestCurrentLocation(
        manager: LocationManager,
        provider: String,
        timeoutMs: Long
    ): Location? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine<Location?> { continuation ->
            val signal = CancellationSignal()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val executor = ContextCompat.getMainExecutor(appContext)
                manager.getCurrentLocation(provider, signal, executor) { location ->
                    if (continuation.isActive) continuation.resume(location)
                }
                continuation.invokeOnCancellation { signal.cancel() }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        runCatching { manager.removeUpdates(this) }
                        if (continuation.isActive) continuation.resume(location)
                    }

                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                }
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                continuation.invokeOnCancellation {
                    runCatching { manager.removeUpdates(listener) }
                }
            }
        }
    }

    private fun errorJson(message: String): String =
        buildJsonObject { put("error", message) }.toString()

    companion object {
        private const val REQUEST_TIMEOUT_MS = 3_000L
    }
}
