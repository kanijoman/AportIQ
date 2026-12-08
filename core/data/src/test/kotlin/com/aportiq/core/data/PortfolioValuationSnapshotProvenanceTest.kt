package com.aportiq.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PortfolioValuationSnapshotProvenanceTest {
    @Test
    fun digestIgnoresEventsAfterValuationAndDetectsLaterBackdatedLedgerChanges() {
        val valuationAt = 1_796_702_400_000L
        val original = listOf(event("deposit-1", valuationAt - 1_000L, "100"))
        val future = event("future", valuationAt + 1_000L, "50")
        val digest = PortfolioValuationSnapshotProvenance.digest(
            "portfolio-1", valuationAt, original, "performance-payload"
        )
        assertEquals(
            digest,
            PortfolioValuationSnapshotProvenance.digest(
                "portfolio-1", valuationAt, original + future, "performance-payload"
            )
        )
        assertNotEquals(
            digest,
            PortfolioValuationSnapshotProvenance.digest(
                "portfolio-1", valuationAt,
                original + event("backdated", valuationAt - 500L, "25"),
                "performance-payload"
            )
        )
        assertNotEquals(
            digest,
            PortfolioValuationSnapshotProvenance.digest(
                "portfolio-1", valuationAt, original, "changed-payload"
            )
        )
    }

    private fun event(id: String, at: Long, amount: String) = LedgerEventEntity(
        id = id,
        portfolioId = "portfolio-1",
        instrumentId = null,
        type = "DEPOSIT",
        currency = "EUR",
        quantity = "0",
        unitPrice = "0",
        fee = "0",
        cashAmount = amount,
        occurredAtEpochMillis = at,
        accountAttribution = "PORTFOLIO"
    )
}
