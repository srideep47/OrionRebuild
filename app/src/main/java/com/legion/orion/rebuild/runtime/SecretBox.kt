package com.legion.orion.rebuild.runtime

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The key remains in Android Keystore. Bind each ciphertext to its account and purpose. */
internal class SecretBox(private val key: () -> SecretKey) {
    fun seal(purpose: String, secret: String): String {
        if (secret.isEmpty()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(purpose.toByteArray())
        val iv = cipher.iv
        check(iv.size == 12)
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(secret.toByteArray()))
    }

    fun open(purpose: String, value: String): String {
        if (value.isEmpty()) return ""
        val data = Base64.getDecoder().decode(value)
        require(data.size >= 28) { "Invalid credential record" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(purpose.toByteArray())
        return cipher.doFinal(data, 12, data.size - 12).decodeToString()
    }

    companion object {
        private const val ALIAS = "orion.credentials.v1"
        private val deviceKey by lazy {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }
        val device = SecretBox { deviceKey }
    }
}
