package dev.openassist.core.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.openassist.core.data.SecretCipher
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-GCM encryption backed by a non-exportable Android Keystore key.
 * Ciphertext format: base64(iv) + ":" + base64(ciphertext+tag).
 */
class CryptoManager(private val alias: String = "openassist_secrets_v1") : SecretCipher {
    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    override fun encrypt(plainText: String): String =
        AesGcmCiphertext.encrypt(getOrCreateKey(), plainText)

    override fun decrypt(encoded: String): String =
        AesGcmCiphertext.decrypt(getOrCreateKey(), encoded)
}

/**
 * AES-GCM ciphertext formatting shared by [CryptoManager]. Kept independent of
 * Android Keystore so the format and tamper checks can be exercised on the JVM.
 */
internal object AesGcmCiphertext {
    private val encoder: Base64.Encoder = Base64.getEncoder().withoutPadding()
    private val decoder: Base64.Decoder = Base64.getDecoder()

    fun encrypt(key: SecretKey, plainText: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val cipherText = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return encoder.encodeToString(cipher.iv) + ":" + encoder.encodeToString(cipherText)
    }

    fun decrypt(key: SecretKey, encoded: String): String {
        val parts = encoded.split(':', limit = 2)
        require(parts.size == 2) { "Malformed ciphertext" }
        val iv = decoder.decode(parts[0])
        val cipherText = decoder.decode(parts[1])
        require(iv.size == 12) { "Invalid IV length" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }
}
