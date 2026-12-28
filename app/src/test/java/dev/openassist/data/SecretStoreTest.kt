package dev.openassist.data

import android.content.Context
import dev.openassist.core.data.SecretCipher
import dev.openassist.core.data.SecretStore
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SecretStoreTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private class FakeCipher : SecretCipher {
        var failDecrypt = false
        override fun encrypt(plainText: String): String =
            "enc:" + Base64.getEncoder().encodeToString(plainText.toByteArray(Charsets.UTF_8))

        override fun decrypt(encoded: String): String {
            if (failDecrypt) throw IllegalStateException("decrypt failed")
            require(encoded.startsWith("enc:")) { "unexpected ciphertext" }
            return String(
                Base64.getDecoder().decode(encoded.removePrefix("enc:")),
                Charsets.UTF_8
            )
        }
    }

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("openassist_secrets", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `stores encrypted API keys per profile and overwrites cleanly`() {
        val cipher = FakeCipher()
        val store = SecretStore(context, cipher)

        store.set("p1", "secret-one")
        store.set("p2", "secret-two")

        assertEquals("secret-one", store.get("p1"))
        assertEquals("secret-two", store.get("p2"))
        assertNull(store.get("missing"))
        val rawPrefs = context.getSharedPreferences("openassist_secrets", Context.MODE_PRIVATE)
        assertEquals("enc:" + Base64.getEncoder().encodeToString("secret-one".toByteArray()), rawPrefs.getString("p1", null))
        assertFalse(rawPrefs.all.values.any { it.toString().contains("secret-one") })

        store.set("p1", "replacement")
        assertEquals("replacement", store.get("p1"))
        assertEquals("secret-two", store.get("p2"))
    }

    @Test
    fun `blank values delete existing entries`() {
        val store = SecretStore(context, FakeCipher())
        store.set("p1", "secret")
        store.set("p1", "   ")
        assertNull(store.get("p1"))
        assertFalse(
            context.getSharedPreferences("openassist_secrets", Context.MODE_PRIVATE)
                .contains("p1")
        )
    }

    @Test
    fun `decrypt failures and corrupt values return null without throwing`() {
        val cipher = FakeCipher()
        val store = SecretStore(context, cipher)
        store.set("p1", "secret")

        cipher.failDecrypt = true
        assertNull(store.get("p1"))

        cipher.failDecrypt = false
        context.getSharedPreferences("openassist_secrets", Context.MODE_PRIVATE)
            .edit()
            .putString("corrupt", "not-ciphertext")
            .commit()
        assertNull(store.get("corrupt"))
        assertTrue(store.get("p1") == "secret")
    }

    @Test
    fun `delete and clear remove stored keys`() {
        val store = SecretStore(context, FakeCipher())
        store.set("p1", "secret-one")
        store.set("p2", "secret-two")

        store.delete("p1")
        assertNull(store.get("p1"))
        assertEquals("secret-two", store.get("p2"))

        store.clear()
        assertNull(store.get("p2"))
    }
}
