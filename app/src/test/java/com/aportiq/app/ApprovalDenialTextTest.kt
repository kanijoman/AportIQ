package com.aportiq.app

import com.aportiq.core.data.DecisionDeniedException
import com.aportiq.core.domain.MarketDenial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** CodeRabbit #331: why an approved order was not sent reads in Spanish, not as the repository's English message. */
class ApprovalDenialTextTest {
    @Test fun everyMarketDenialHasItsOwnSpanishText() {
        val texts = MarketDenial.entries.associateWith { ApprovalDenialText.describe(DecisionDeniedException(it)) }
        assertEquals(MarketDenial.entries.size, texts.values.toSet().size)
        texts.values.forEach { assertTrue(it, it.startsWith("La orden no se envía")) }
        assertTrue(texts.getValue(MarketDenial.PRICE_MOVED).contains("precio"))
        assertTrue(texts.getValue(MarketDenial.COSTS_CHANGED).contains("costes"))
    }

    @Test fun aDecisionThatNoLongerAuthorizesThePayloadOrHasExpiredSaysSo() {
        assertEquals(
            "La orden no se envía: la última decisión de riesgo no aprueba esta propuesta o ha caducado. " +
                "Vuelve a aprobarla para evaluarla de nuevo.",
            ApprovalDenialText.describe(DecisionDeniedException(null))
        )
    }
}
