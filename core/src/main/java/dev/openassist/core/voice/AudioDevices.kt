package dev.openassist.core.voice

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import java.net.URLDecoder
import java.net.URLEncoder

data class AudioDeviceChoice(
    val key: String,
    val label: String
)

/** Enumerates connected input/output audio devices and resolves saved selections. */
object AudioDevices {
    private val excludedTypes = setOf(
        AudioDeviceInfo.TYPE_UNKNOWN,
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
        AudioDeviceInfo.TYPE_TELEPHONY,
        AudioDeviceInfo.TYPE_FM_TUNER,
        AudioDeviceInfo.TYPE_TV_TUNER
    )

    fun inputChoices(context: Context): List<AudioDeviceChoice> =
        rawInputDevices(context)
            .map { AudioDeviceChoice(key(it), label(it, isInput = true)) }
            .distinctBy { it.key }

    fun outputChoices(context: Context): List<AudioDeviceChoice> =
        rawOutputDevices(context)
            .map { AudioDeviceChoice(key(it), label(it, isInput = false)) }
            .distinctBy { it.key }

    fun resolveInput(context: Context, key: String?): AudioDeviceInfo? =
        resolve(rawInputDevices(context), key)

    fun resolveOutput(context: Context, key: String?): AudioDeviceInfo? =
        resolve(rawOutputDevices(context), key)

    fun key(device: AudioDeviceInfo): String {
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { device.address }.getOrNull().orEmpty()
        } else ""
        val name = runCatching { device.productName?.toString() }.getOrNull().orEmpty()
        return "${device.type}|${encode(address)}|${encode(name)}"
    }

    fun describeKey(key: String?): String {
        if (key.isNullOrBlank()) return "Phone default"
        val parts = key.split('|', limit = 3)
        val type = parts.getOrNull(0)?.toIntOrNull()
        val name = decode(parts.getOrNull(2).orEmpty())
        val base = type?.let { typeLabel(it) } ?: "Audio device"
        return if (name.isNotBlank() && !name.equals("unknown", ignoreCase = true)) "$base — $name" else base
    }

    private fun rawInputDevices(context: Context): List<AudioDeviceInfo> {
        val manager = context.applicationContext.getSystemService(AudioManager::class.java)
            ?: return emptyList()
        return try {
            manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .asSequence()
                .filter { it.type !in excludedTypes }
                .sortedWith(compareBy<AudioDeviceInfo> { priority(it.type) }
                    .thenBy { label(it, isInput = true) })
                .toList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun rawOutputDevices(context: Context): List<AudioDeviceInfo> {
        val manager = context.applicationContext.getSystemService(AudioManager::class.java)
            ?: return emptyList()
        return try {
            manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .asSequence()
                .filter { it.type !in excludedTypes }
                .sortedWith(compareBy<AudioDeviceInfo> { priority(it.type) }
                    .thenBy { label(it, isInput = false) })
                .toList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun resolve(devices: List<AudioDeviceInfo>, key: String?): AudioDeviceInfo? {
        if (key.isNullOrBlank()) return null
        devices.firstOrNull { key(it) == key }?.let { return it }
        val parts = key.split('|', limit = 3)
        val type = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val address = decode(parts.getOrNull(1).orEmpty())
        val name = decode(parts.getOrNull(2).orEmpty())
        return devices.firstOrNull { device ->
            device.type == type && run {
                val deviceAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    runCatching { device.address }.getOrNull().orEmpty()
                } else ""
                val deviceName = runCatching { device.productName?.toString() }.getOrNull().orEmpty()
                (address.isNotBlank() && deviceAddress == address) ||
                    (name.isNotBlank() && deviceName == name)
            }
        } ?: devices.firstOrNull { it.type == type }
    }

    private fun label(device: AudioDeviceInfo, isInput: Boolean): String {
        val type = typeLabel(device.type)
        val name = runCatching { device.productName?.toString() }.getOrNull()
            ?.trim()
            .orEmpty()
        return if (name.isNotBlank() && !name.equals("unknown", ignoreCase = true) && name != type) {
            "$type — $name"
        } else {
            type
        }
    }

    private fun priority(type: Int): Int = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> 0
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> 1
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> 2
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> 3
        else -> 4
    }

    private fun typeLabel(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone microphone"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headset"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth headset"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth audio"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE headset"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE speaker"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB audio"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB audio accessory"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
        AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI eARC"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "Analog audio"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Digital audio"
        AudioDeviceInfo.TYPE_AUX_LINE -> "Aux audio"
        AudioDeviceInfo.TYPE_HEARING_AID -> "Hearing aid"
        AudioDeviceInfo.TYPE_DOCK -> "Dock audio"
        AudioDeviceInfo.TYPE_DOCK_ANALOG -> "Dock analog audio"
        AudioDeviceInfo.TYPE_BUS -> "Audio bus"
        AudioDeviceInfo.TYPE_IP -> "Network audio"
        else -> "Audio device"
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }
}

/**
 * Best-effort audio routing for Android's communication use case (Android 12+).
 * Used to request Bluetooth/USB/built-in devices for TTS, which does not expose
 * a per-device API of its own.
 */
object AudioRouting {
    private val lock = Any()
    private var appliedByUs = false
    private var hadPrevious = false
    private var previousDevice: AudioDeviceInfo? = null

    fun applyOutput(context: Context, device: AudioDeviceInfo?): Boolean {
        if (device == null) {
            restore(context)
            return false
        }
        return applyCommunicationDevice(context, device)
    }

    fun applyInput(context: Context, device: AudioDeviceInfo?): Boolean {
        if (device == null) {
            restore(context)
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.applicationContext.getSystemService(AudioManager::class.java)
            if (device.type == AudioDeviceInfo.TYPE_BUILTIN_MIC && manager != null) {
                val builtInOutput = runCatching {
                    manager.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                            it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    }
                }.getOrNull()
                if (builtInOutput != null) {
                    return applyCommunicationDevice(context, builtInOutput)
                }
            }
        }
        return applyCommunicationDevice(context, device)
    }

    fun restore(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        synchronized(lock) {
            if (!appliedByUs) return
            val manager = context.applicationContext.getSystemService(AudioManager::class.java)
            runCatching {
                val previous = previousDevice
                if (hadPrevious && previous != null) {
                    manager?.setCommunicationDevice(previous)
                } else {
                    manager?.clearCommunicationDevice()
                }
            }
            appliedByUs = false
            hadPrevious = false
            previousDevice = null
        }
    }

    private fun applyCommunicationDevice(context: Context, requested: AudioDeviceInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val manager = context.applicationContext.getSystemService(AudioManager::class.java)
            ?: return false
        return try {
            val available = manager.availableCommunicationDevices
            val target = available.firstOrNull { matches(it, requested) }
                ?: available.firstOrNull { it.id == requested.id }
                ?: available.firstOrNull { it.type == requested.type }
                ?: return false
            synchronized(lock) {
                if (!appliedByUs) {
                    previousDevice = manager.communicationDevice
                    hadPrevious = previousDevice != null
                }
                val ok = manager.setCommunicationDevice(target)
                if (ok) appliedByUs = true
                ok
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun matches(candidate: AudioDeviceInfo, requested: AudioDeviceInfo): Boolean {
        if (candidate.id == requested.id) return true
        if (candidate.type != requested.type) return false
        val candidateAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { candidate.address }.getOrNull().orEmpty()
        } else ""
        val requestedAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { requested.address }.getOrNull().orEmpty()
        } else ""
        if (candidateAddress.isNotBlank() && requestedAddress.isNotBlank()) {
            return candidateAddress == requestedAddress
        }
        val candidateName = runCatching { candidate.productName?.toString() }.getOrNull().orEmpty()
        val requestedName = runCatching { requested.productName?.toString() }.getOrNull().orEmpty()
        return candidateName.isNotBlank() && candidateName == requestedName
    }
}
