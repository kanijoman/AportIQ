package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioValuationSnapshotValidatorTest {
    private fun snapshot(
        portfolioId: String = "portfolio-1",
        date: String = "2026-12-08",
        valuationAt: Long = 1_796_702_400_000L,
        capturedAt: Long = valuationAt,
        baseCurrency: String = "EUR",
        equity: String = "120",
        market: String = "80",
        cash: String = "40",
        externalFlows: String = "15",
        policy: String = "fx-selection-v1",
        digest: String = "a".repeat(64),
        maxAge: Long = 604_800_000L
    ) = PortfolioValuationSnapshot(
        portfolioId = portfolioId,
        valuationDateUtc = date,
        valuationAtEpochMillis = valuationAt,
        capturedAtEpochMillis = capturedAt,
        baseCurrency = baseCurrency,
        totalEquityBase = BigDecimal(equity),
        marketValueBase = BigDecimal(market),
        cashValueBase = BigDecimal(cash),
        externalFlowsBase = BigDecimal(externalFlows),
        fxSelectionPolicyVersion = policy,
        provenanceDigest = digest,
        maxDataAgeMillis = maxAge
    )

    @Test
    fun acceptsCompleteReconciledSnapshot() {
        val value = snapshot()
        PortfolioValuationSnapshotValidator.validate(value)
        assertTrue(value.provenanceDigest.matches(Regex("[a-f0-9]{64}")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSnapshotDateThatDoesNotMatchUtcValuationDate() {
        PortfolioValuationSnapshotValidator.validate(snapshot(date = "2026-12-07"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEquityThatDoesNotReconcileWithCashAndMarketValue() {
        PortfolioValuationSnapshotValidator.validate(snapshot(equity = "121"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCaptureTimestampBeforeValuationTimestamp() {
        PortfolioValuationSnapshotValidator.validate(
            snapshot(capturedAt = 1_796_702_399_999L)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMissingProvenanceDigest() {
        PortfolioValuationSnapshotValidator.validate(snapshot(digest = ""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeMarketValue() {
        PortfolioValuationSnapshotValidator.validate(snapshot(market = "-1", cash = "121"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroOrNegativeFreshnessLimit() {
        PortfolioValuationSnapshotValidator.validate(snapshot(maxAge = 0L))
    }
}
