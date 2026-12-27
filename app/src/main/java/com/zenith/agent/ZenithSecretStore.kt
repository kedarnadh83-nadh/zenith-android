package com.zenith.agent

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
 * Stores provider credentials encrypted with a non-exportable Android Keystore key.
 * The legacy plaintext preference is migrated only after encrypted storage succeeds.
 */
class ZenithSecretStore(context: Context) {
    private val appContext = context.applicationContext
    private val securePrefs = appContext.getSharedPreferences("zenith_secrets", Context.MODE_PRIVATE)
    private val legacyPrefs = appContext.getSharedPreferences("zenith_prefs", Context.MODE_PRIVATE)

    @Synchronized
    fun saveApiKey(rawValue: String): Boolean {
        val value = rawValue.trim()
        if (value.isEmpty()) {
            return securePrefs.edit().remove(KEY_CIPHERTEXT).commit() &&
                legacyPrefs.edit().remove(LEGACY_API_KEY).commit()
        }
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val packed = cipher.iv + encrypted
            securePrefs.edit()
                .putString(KEY_CIPHERTEXT, Base64.encodeToString(packed, Base64.NO_WRAP))
                .commit()
                .also { saved ->
                    if (saved) legacyPrefs.edit().remove(LEGACY_API_KEY).commit()
                }
        }.getOrDefault(false)
    }

    @Synchronized
    fun getApiKey(): String {
        val encoded = securePrefs.getString(KEY_CIPHERTEXT, null)
        if (!encoded.isNullOrBlank()) {
            return runCatching {
                val packed = Base64.decode(encoded, Base64.NO_WRAP)
                require(packed.size > IV_LENGTH)
                val iv = packed.copyOfRange(0, IV_LENGTH)
                val encrypted = packed.copyOfRange(IV_LENGTH, packed.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
                String(cipher.doFinal(encrypted), Charsets.UTF_8)
            }.getOrDefault("")
        }

        // One-time migration from the old plaintext preference. Do not use the
        // legacy value unless encryption has been persisted successfully.
        val legacy = legacyPrefs.getString(LEGACY_API_KEY, "").orEmpty().trim()
        if (legacy.isNotEmpty() && saveApiKey(legacy)) return legacy
        return ""
    }

    @Synchronized
    fun clearApiKey(): Boolean {
        val stored = securePrefs.edit().remove(KEY_CIPHERTEXT).commit()
        val legacy = legacyPrefs.edit().remove(LEGACY_API_KEY).commit()
        return stored && legacy
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            generateKey()
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "zenith.provider.api-key.v1"
        const val KEY_CIPHERTEXT = "api_key_gcm_v1"
        const val LEGACY_API_KEY = "api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_BITS = 128
    }
}
