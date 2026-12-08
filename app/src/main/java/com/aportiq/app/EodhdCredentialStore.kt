package com.aportiq.app

import android.content.Context
import android.content.SharedPreferences
import javax.crypto.SecretKey

internal interface EodhdSecretKeyProvider {
    fun getOrCreate(): SecretKey
    fun delete()
}

/** Encrypted storage for the EODHD API token; Android Keystore implementation follows in GREEN. */
class EodhdCredentialStore internal constructor(
    private val preferences: SharedPreferences,
    private val keyProvider: EodhdSecretKeyProvider
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("aportiq_market_data_credentials", Context.MODE_PRIVATE),
        AndroidKeyStoreSecretKeyProvider()
    )

    fun save(token: String) {
        throw UnsupportedOperationException("Encrypted EODHD credential storage is not implemented yet")
    }

    fun read(): String? = null

    fun clear() {
        throw UnsupportedOperationException("Encrypted EODHD credential storage is not implemented yet")
    }

    internal companion object {
        const val PREFERENCE_KEY = "eodhd_api_token"
    }
}

private class AndroidKeyStoreSecretKeyProvider : EodhdSecretKeyProvider {
    override fun getOrCreate(): SecretKey =
        throw UnsupportedOperationException("Android Keystore key creation is not implemented yet")

    override fun delete() {
        throw UnsupportedOperationException("Android Keystore key deletion is not implemented yet")
    }
}
