package dev.openassist.core.crypto

import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoManagerTest {
    private fun key(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `round trips unicode and uses a fresh iv for every encryption`() {
        val key = key()
        val plain = "sk-秘密-\uD83D\uDD10-emoji"
        val first = AesGcmCiphertext.encrypt(key, plain)
        val second = AesGcmCiphertext.encrypt(key, plain)

        assertNotEquals(first, second)
        assertTrue(first.contains(":"))
        assertEquals(2, first.split(':').size)
        assertEquals(plain, AesGcmCiphertext.decrypt(key, first))
        assertEquals(plain, AesGcmCiphertext.decrypt(key, second))
    }

    @Test
    fun `rejects tampered ciphertext and wrong keys`() {
        val key = key()
        val encoded = AesGcmCiphertext.encrypt(key, "secret-one")
        val parts = encoded.split(':', limit = 2)
        val body = java.util.Base64.getDecoder().decode(parts[1])
        body[0] = (body[0].toInt() xor 0x01).toByte()
        val tampered = parts[0] + ":" +
            java.util.Base64.getEncoder().withoutPadding().encodeToString(body)
        assertThrows(GeneralSecurityException::class.java) {
            AesGcmCiphertext.decrypt(key, tampered)
        }
        assertThrows(GeneralSecurityException::class.java) {
            AesGcmCiphertext.decrypt(key(), encoded)
        }
    }

    @Test
    fun `rejects malformed formats and invalid iv lengths`() {
        val key = key()
        for (bad in listOf("", "no-separator", ":abc", "abc:", "AAAA:AAAA")) {
            assertThrows(IllegalArgumentException::class.java) {
                AesGcmCiphertext.decrypt(key, bad)
            }
        }
    }
}
