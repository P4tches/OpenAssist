package dev.openassist.core.data

import android.content.Context
import dev.openassist.core.crypto.CryptoManager

class SecretStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("openassist_secrets", Context.MODE_PRIVATE)
    private val crypto = CryptoManager()

    fun set(profileId: String, apiKey: String) {
        if (apiKey.isBlank()) {
            delete(profileId)
            return
        }
        prefs.edit().putString(profileId, crypto.encrypt(apiKey)).apply()
    }

    fun get(profileId: String): String? {
        val stored = prefs.getString(profileId, null) ?: return null
        return try {
            crypto.decrypt(stored)
        } catch (_: Exception) {
            null
        }
    }

    fun delete(profileId: String) {
        prefs.edit().remove(profileId).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
