package com.windbro.fa

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps only the Windscribe session hash on the device, encrypted with a
 * hardware-backed Android Keystore key. The account password is never saved.
 */
class SessionVault(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var sessionHash: String?
        get() = readEncrypted(KEY_ENTRY)
        set(value) = writeEncrypted(KEY_ENTRY, value, clearAllOnNull = true)

    /** WireGuard private key, encrypted the same way; never leaves the device. */
    var wgPrivateKey: String?
        get() = readEncrypted(KEY_WG)
        set(value) = writeEncrypted(KEY_WG, value, clearAllOnNull = false)

    /** Stable device id sent with WireGuard key registration. */
    val deviceId: String
        get() = prefs.getString(KEY_DEVICE, null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_DEVICE, it).apply()
        }

    private fun readEncrypted(entry: String): String? = runCatching {
            val stored = prefs.getString(entry, null) ?: return null
            val parts = stored.split(":")
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, vaultKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        }.getOrNull()

    private fun writeEncrypted(entry: String, value: String?, clearAllOnNull: Boolean) {
            if (value == null) {
                if (clearAllOnNull) prefs.edit().clear().apply()
                else prefs.edit().remove(entry).apply()
                return
            }
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, vaultKey())
            }
            val encode = { bytes: ByteArray -> Base64.encodeToString(bytes, Base64.NO_WRAP) }
            val packed = encode(cipher.iv) + ":" + encode(cipher.doFinal(value.toByteArray(Charsets.UTF_8)))
            prefs.edit().putString(entry, packed).apply()
        }

    private fun vaultKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "windbro_session"
        const val KEY_ENTRY = "session"
        const val KEY_WG = "wg_private_key"
        const val KEY_DEVICE = "device_id"
        const val KEY_ALIAS = "windbro_fa_session_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}
