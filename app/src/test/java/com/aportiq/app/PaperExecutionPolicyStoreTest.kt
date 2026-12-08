package com.aportiq.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.aportiq.core.domain.PaperExecutionPolicy
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PaperExecutionPolicyStoreTest {
    private lateinit var preferences: android.content.SharedPreferences

    @Before
    fun setUp() {
        preferences = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("paper-policy-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
    }

    @Test
    fun persistsAndRestoresExactFeeAndSlippageAssumptions() {
        val store = PaperExecutionPolicyStore(preferences)
        val policy = PaperExecutionPolicy(
            maxQuoteAgeMillis = 900_000L,
            slippageBps = BigDecimal("12.5"),
            fixedFee = BigDecimal("0.75"),
            proportionalFeeRate = BigDecimal("0.0015")
        )

        store.save(policy)

        val restored = requireNotNull(store.read())
        assertEquals(policy.maxQuoteAgeMillis, restored.maxQuoteAgeMillis)
        assertEquals(0, policy.slippageBps.compareTo(restored.slippageBps))
        assertEquals(0, policy.fixedFee.compareTo(restored.fixedFee))
        assertEquals(0, policy.proportionalFeeRate.compareTo(restored.proportionalFeeRate))
    }

    @Test
    fun noPolicyIsReturnedUntilEveryCostAssumptionHasBeenSaved() {
        assertNull(PaperExecutionPolicyStore(preferences).read())
    }

    @Test
    fun rejectsNegativeFeesAndUnboundedSlippage() {
        val store = PaperExecutionPolicyStore(preferences)
        assertThrows(IllegalArgumentException::class.java) {
            store.save(PaperExecutionPolicy(21L * 60L * 1_000L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO))
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.save(PaperExecutionPolicy(60_000L, BigDecimal("10000"), BigDecimal.ZERO, BigDecimal.ZERO))
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.save(PaperExecutionPolicy(60_000L, BigDecimal.ZERO, BigDecimal("-0.01"), BigDecimal.ZERO))
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.save(PaperExecutionPolicy(60_000L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("1.01")))
        }
    }
}
