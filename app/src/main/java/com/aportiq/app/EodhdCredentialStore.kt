package com.aportiq.app

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface EodhdSecretKeyProvider {
    fun getOrCreate(): SecretKey
    fun getExisting(): SecretKey?
    fun delete()
}

/**
 * Stores the EODHD token encrypted with AES-GCM. The encryption key is held by Android Keystore;
 * only the random IV and authenticated ciphertext are persisted in app-private preferences.
 */
class EodhdCredentialStore internal constructor(
    private val preferences: SharedPreferences,
    private val keyProvider: EodhdSecretKeyProvider
) {
    constructor(context: Context) : this(
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
        AndroidKeyStoreSecretKeyProvider()
    )

    fun save(token: String) {
        require(token.isNotBlank()) { "EODHD API token must not be blank" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.getOrCreate())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val payload = cipher.iv + encrypted
        check(
            preferences.edit()
                .putString(PREFERENCE_KEY, Base64.encodeToString(payload, Base64.NO_WRAP))
                .commit()
        ) { "Unable to persist encrypted EODHD credentials" }
    }

    fun read(): String? {
        val encoded = preferences.getString(PREFERENCE_KEY, null) ?: return null
        return try {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            require(payload.size > GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES)
            val iv = payload.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val encrypted = payload.copyOfRange(GCM_IV_LENGTH_BYTES, payload.size)
            val key = keyProvider.getExisting() ?: return discardUnreadableCredential()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            discardUnreadableCredential()
        } catch (_: IllegalArgumentException) {
            discardUnreadableCredential()
        }
    }

    fun clear() {
        check(preferences.edit().remove(PREFERENCE_KEY).commit()) {
            "Unable to clear encrypted EODHD credentials"
        }
        keyProvider.delete()
    }

    private fun discardUnreadableCredential(): String? {
        preferences.edit().remove(PREFERENCE_KEY).commit()
        keyProvider.delete()
        return null
    }

    internal companion object {
        const val PREFERENCE_KEY = "eodhd_api_token"
        private const val PREFERENCES_NAME = "aportiq_market_data_credentials"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val GCM_TAG_LENGTH_BYTES = GCM_TAG_LENGTH_BITS / 8
    }
}

private class AndroidKeyStoreSecretKeyProvider : EodhdSecretKeyProvider {
    override fun getOrCreate(): SecretKey = getExisting() ?: KeyGenerator
        .getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        .apply {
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
        }
        .generateKey()

    override fun getExisting(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    override fun delete() {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "aportiq_eodhd_api_token_v1"
    }
}
