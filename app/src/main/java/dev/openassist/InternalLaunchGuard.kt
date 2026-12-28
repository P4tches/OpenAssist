package dev.openassist

import android.content.Context
import android.content.Intent
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Authenticates internal AssistActivity launches (wake word, history, settings
 * return paths) with a random app-private token. AssistActivity must remain
 * exported for the system ACTION_ASSIST intent, so external apps could
 * otherwise send our internal action/extras directly.
 */
object InternalLaunchGuard {
    private const val PREFS = "openassist_internal_launch"
    private const val KEY = "token"
    private const val EXTRA_TOKEN = "dev.openassist.extra.INTERNAL_TOKEN"

    @Volatile
    private var cachedToken: String? = null

    @Synchronized
    private fun token(context: Context): String {
        cachedToken?.let { return it }
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY, null)
        if (!existing.isNullOrBlank()) {
            cachedToken = existing
            return existing
        }
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val generated = Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
        prefs.edit().putString(KEY, generated).commit()
        cachedToken = generated
        return generated
    }

    fun protect(context: Context, intent: Intent): Intent =
        intent.putExtra(EXTRA_TOKEN, token(context))

    fun isInternal(context: Context, intent: Intent?): Boolean {
        val provided = intent?.getStringExtra(EXTRA_TOKEN) ?: return false
        val expected = token(context)
        return MessageDigest.isEqual(
            provided.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }
}
