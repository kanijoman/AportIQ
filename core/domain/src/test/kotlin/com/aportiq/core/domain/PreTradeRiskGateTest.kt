package com.aportiq.core.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PreTradeRiskGateTest {
    @Test
    fun contextCaptureFailureFailsClosedWithoutEscapingToApprovalFlow() = runBlocking {
        val result = PreTradeRiskGate.evaluateSafely {
            throw IllegalStateException("valuation snapshot unavailable")
        }

        assertFalse(result.allowed)
        assertNull(result.decision)
        assertEquals(PreTradeRiskGate.EVALUATION_FAILED, result.rejectionCode)
    }

    @Test
    fun checkedContextCaptureFailureFailsClosed() = runBlocking {
        val result = PreTradeRiskGate.evaluateSafely {
            throw IOException("market data store unavailable")
        }

        assertFalse(result.allowed)
        assertNull(result.decision)
        assertEquals(PreTradeRiskGate.EVALUATION_FAILED, result.rejectionCode)
    }

    @Test
    fun missingContextFromCaptureFailsClosed() = runBlocking {
        val result = PreTradeRiskGate.evaluateSafely { null }

        assertFalse(result.allowed)
        assertNull(result.decision)
        assertEquals(PreTradeRiskGate.MISSING_CONTEXT, result.rejectionCode)
    }

    @Test
    fun cancellationIsPropagatedAndNeverConvertedToRiskRejection() = runBlocking {
        val cancellation = CancellationException("caller cancelled")
        try {
            PreTradeRiskGate.evaluateSafely { throw cancellation }
            throw AssertionError("Cancellation must propagate")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }

    @Test
    fun missingRiskContextFailsClosedWithoutDecision() {
        val result = PreTradeRiskGate.evaluate(null)

        assertFalse(result.allowed)
        assertNull(result.decision)
        assertEquals(PreTradeRiskGate.MISSING_CONTEXT, result.rejectionCode)
    }
}
