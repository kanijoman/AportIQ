package com.aportiq.core.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

class PreTradeRiskGateTest {
    @Test
    fun contextCaptureFailureFailsClosedWithoutEscapingToApprovalFlow() {
        val result = PreTradeRiskGate.evaluateSafely {
            throw IllegalStateException("valuation snapshot unavailable")
        }

        assertFalse(result.allowed)
        assertNull(result.decision)
        assertEquals(PreTradeRiskGate.EVALUATION_FAILED, result.rejectionCode)
    }

    @Test
    fun missingContextFromCaptureFailsClosed() {
        val result = PreTradeRiskGate.evaluateSafely { null }

        assertFalse(result.allowed)
        assertNull(result.decision)
        assertEquals(PreTradeRiskGate.MISSING_CONTEXT, result.rejectionCode)
    }

    @Test
    fun missingRiskContextFailsClosedWithoutDecision() {
        val result = PreTradeRiskGate.evaluate(null)

        assertFalse(result.allowed)
        assertNull(result.decision)
        assertEquals(PreTradeRiskGate.MISSING_CONTEXT, result.rejectionCode)
    }
}
