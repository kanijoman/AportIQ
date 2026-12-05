package com.aportiq.app

import com.aportiq.core.data.EcbFxProviderException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EcbFxWorkPolicyTest {
    @Test
    fun retriesTransientProviderFailures() {
        assertTrue(EcbFxWorkPolicy.shouldRetry(EcbFxProviderException("ECB temporarily unavailable", retryable = true)))
    }

    @Test
    fun doesNotRetryInvalidProviderResponses() {
        assertFalse(EcbFxWorkPolicy.shouldRetry(EcbFxProviderException("ECB schema is invalid", retryable = false)))
    }

    @Test
    fun retriesUnclassifiedIoFailuresButNotProgrammingErrors() {
        assertTrue(EcbFxWorkPolicy.shouldRetry(java.io.IOException("socket closed")))
        assertFalse(EcbFxWorkPolicy.shouldRetry(IllegalStateException("invalid state")))
    }
}
