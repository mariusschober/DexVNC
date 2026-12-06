package io.github.mariusschober.dexvnc.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts connection passwords with an AES-256-GCM key in the Android Keystore.
 *
 * Blob format: Base64(iv ‖ ciphertext), with the 12-byte IV that the Keystore generates.
 * The key is not user-authentication bound and not StrongBox-backed, so it works on every
 * device with a Keystore. Plaintext is never stored as a fallback.
 */
object SecretBox {
    private const val TAG = "DexVNC/Secret"
    private const val KEY_ALIAS = "dexvnc_conn_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    /**
     * Encrypts [plain]. Throws [IllegalStateException] when the Keystore cannot be used, so the
     * caller can refuse to save rather than store the password unprotected.
     */
    @Synchronized
    fun encrypt(plain: String): String {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            return Base64.getEncoder().encodeToString(iv + ciphertext)
        } catch (e: Exception) {
            throw IllegalStateException("Keystore encryption failed (${e.javaClass.simpleName})")
        }
    }

    /**
     * Returns the plaintext, or null when the blob cannot be decrypted (for example after the
     * Keystore key was lost in a restore). Never generates a key and never logs the value.
     */
    @Synchronized
    fun decrypt(blob: String): String? {
        try {
            val key = existingKey() ?: run {
                Log.w(TAG, "Keystore key is missing; stored passwords cannot be decrypted")
                return null
            }
            val bytes = Base64.getDecoder().decode(blob)
            if (bytes.size <= IV_BYTES) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(TAG_BITS, bytes.copyOfRange(0, IV_BYTES)),
            )
            val plain = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
            return String(plain, Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Stored password could not be decrypted (${e.javaClass.simpleName})")
            return null
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun existingKey(): SecretKey? = keyStore().getKey(KEY_ALIAS, null) as? SecretKey

    private fun getOrCreateKey(): SecretKey {
        existingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKey()
    }
}
