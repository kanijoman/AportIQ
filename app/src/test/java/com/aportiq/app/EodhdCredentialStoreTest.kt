package com.aportiq.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EodhdCredentialStoreTest {
    private lateinit var preferences: android.content.SharedPreferences
    private lateinit var keyProvider: TestKeyProvider
    private lateinit var store: EodhdCredentialStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        preferences = context.getSharedPreferences("eodhd-credential-store-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        keyProvider = TestKeyProvider()
        store = EodhdCredentialStore(preferences, keyProvider)
    }

    @After
    fun tearDown() {
        preferences.edit().clear().commit()
    }

    @Test
    fun storesTokenEncryptedAndCanRestoreIt() {
        val token = "private-eodhd-api-token"

        store.save(token)

        val encrypted = preferences.getString(EodhdCredentialStore.PREFERENCE_KEY, null)
        assertFalse(requireNotNull(encrypted).contains(token))
        assertEquals(token, store.read())
    }

    @Test
    fun clearRemovesCiphertextAndDeletesEncryptionKey() {
        store.save("private-eodhd-api-token")

        store.clear()

        assertNull(preferences.getString(EodhdCredentialStore.PREFERENCE_KEY, null))
        assertNull(store.read())
        assertEquals(1, keyProvider.deleteCalls)
    }

    @Test
    fun rejectsBlankToken() {
        assertThrows(IllegalArgumentException::class.java) { store.save("  ") }
    }

    @Test
    fun discardsUnreadableCiphertextInsteadOfReturningGarbage() {
        preferences.edit().putString(EodhdCredentialStore.PREFERENCE_KEY, "not-valid-ciphertext").commit()

        assertNull(store.read())
        assertNull(preferences.getString(EodhdCredentialStore.PREFERENCE_KEY, null))
    }

    private class TestKeyProvider : EodhdSecretKeyProvider {
        private val key: SecretKey = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        var deleteCalls = 0

        override fun getOrCreate(): SecretKey = key
        override fun getExisting(): SecretKey = key
        override fun delete() { deleteCalls++ }
    }
}
