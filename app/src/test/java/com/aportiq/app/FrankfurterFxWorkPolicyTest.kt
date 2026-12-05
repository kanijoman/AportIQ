package com.aportiq.app

import com.aportiq.core.data.FrankfurterFxProviderException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrankfurterFxWorkPolicyTest {
    @Test
    fun retriesTransientFrankfurterFailures() {
        assertTrue(EcbFxWorkPolicy.shouldRetry(
            FrankfurterFxProviderException("Frankfurter temporarily unavailable", retryable = true)
        ))
    }

    @Test
    fun doesNotRetryPermanentFrankfurterPayloadFailures() {
        assertFalse(EcbFxWorkPolicy.shouldRetry(
            FrankfurterFxProviderException("Frankfurter CSV schema is invalid", retryable = false)
        ))
    }
}
