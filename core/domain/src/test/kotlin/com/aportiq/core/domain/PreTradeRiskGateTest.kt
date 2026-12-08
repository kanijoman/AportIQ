package com.aportiq.core.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

class PreTradeRiskGateTest {
    @Test
    fun missingRiskContextFailsClosedWithoutDecision() {
        val result = PreTradeRiskGate.evaluate(null)

        assertFalse(result.allowed)
        assertNull(result.decision)
        assertEquals(PreTradeRiskGate.MISSING_CONTEXT, result.rejectionCode)
    }
}
