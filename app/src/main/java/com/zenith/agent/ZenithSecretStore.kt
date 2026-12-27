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
 * The legacy plaintext API-key preference is migrated only after encrypted storage succeeds.
 */
class ZenithSecretStore(context: Context) {
    private val appContext = context.applicationContext
    private val securePrefs = appContext.getSharedPreferences("zenith_secrets", Context.MODE_PRIVATE)
    private val legacyPrefs = appContext.getSharedPreferences("zenith_prefs", Context.MODE_PRIVATE)

    @Synchronized
    fun saveApiKey(rawValue: String): Boolean {
        val value = rawValue.trim()
        if (value.isEmpty()) return removeSecret(API_KEY_CIPHERTEXT, LEGACY_API_KEY)
        val saved = saveSecret(API_KEY_CIPHERTEXT, value)
        if (saved) legacyPrefs.edit().remove(LEGACY_API_KEY).commit()
        return saved
    }

    @Synchronized
    fun getApiKey(): String {
        readSecret(API_KEY_CIPHERTEXT).takeIf { it.isNotEmpty() }?.let { return it }
        val legacy = legacyPrefs.getString(LEGACY_API_KEY, "").orEmpty().trim()
        if (legacy.isNotEmpty() && saveApiKey(legacy)) return legacy
        return ""
    }

    @Synchronized
    fun saveBrokerToken(rawValue: String): Boolean {
        val value = rawValue.trim()
        return if (value.isEmpty()) securePrefs.edit().remove(BROKER_TOKEN_CIPHERTEXT).commit()
        else saveSecret(BROKER_TOKEN_CIPHERTEXT, value)
    }

    @Synchronized
    fun getBrokerToken(): String = readSecret(BROKER_TOKEN_CIPHERTEXT)

    @Synchronized
    fun clearApiKey(): Boolean = removeSecret(API_KEY_CIPHERTEXT, LEGACY_API_KEY)

    @Synchronized
    fun clearBrokerToken(): Boolean =
        securePrefs.edit().remove(BROKER_TOKEN_CIPHERTEXT).commit()

    private fun saveSecret(storageKey: String, value: String): Boolean = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        securePrefs.edit()
            .putString(storageKey, Base64.encodeToString(packed, Base64.NO_WRAP))
            .commit()
    }.getOrDefault(false)

    private fun readSecret(storageKey: String): String {
        val encoded = securePrefs.getString(storageKey, null) ?: return ""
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

    private fun removeSecret(storageKey: String, legacyKey: String? = null): Boolean {
        val stored = securePrefs.edit().remove(storageKey).commit()
        val legacy = legacyKey?.let { legacyPrefs.edit().remove(it).commit() } ?: true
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
        const val API_KEY_CIPHERTEXT = "api_key_gcm_v1"
        const val BROKER_TOKEN_CIPHERTEXT = "live_broker_token_gcm_v1"
        const val LEGACY_API_KEY = "api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_BITS = 128
    }
}
