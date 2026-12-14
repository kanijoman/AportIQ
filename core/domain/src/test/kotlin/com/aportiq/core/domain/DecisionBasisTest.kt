package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** #246: an approval is tied to the quote and cost policy it was judged with, and lapses when they move. */
class DecisionBasisTest : PreTradeEvaluatorFixture() {
    private val digest = PreTradeDecisionRecord.payloadDigest("request-v1")
    private val costs = PaperExecutionPolicy(60_000L, BigDecimal("10"), BigDecimal("1"), BigDecimal("0.001"))
    private val basis = DecisionBasis(
        bidPrice = BigDecimal("99.90"), askPrice = BigDecimal("100.10"), quoteObservedAtEpochMillis = now - 5,
        quoteSourceId = "EODHD", maxPriceDeviationBps = BigDecimal("25"), costs = costs
    )

    private fun approved(basis: DecisionBasis? = this.basis) = PreTradeDecisionRecord.of(
        PreTradeDecision("proposal-1", PreTradeDecisionStatus.APPROVED, emptyList(), riskSnapshot, now),
        ProposalOrigin.MANUAL, digest, basis
    )

    private fun market(bid: String, ask: String, policy: PaperExecutionPolicy = costs) =
        ApprovalMarket(BigDecimal(bid), BigDecimal(ask), policy)

    @Test fun aDecisionKeepsTheQuoteAndCostsItWasJudgedWith() {
        assertEquals(basis, approved().basis)
        assertEquals(0, BigDecimal("100").compareTo(basis.midPrice))
    }

    @Test fun anUnchangedMarketKeepsTheApproval() {
        assertNull(approved().marketDenial(market("99.90", "100.10")))
    }

    @Test fun theMidMayMoveUpToTheProfilePriceGuardAndNoFurther() {
        // 25 bps of a 100.00 mid is 0.25: 100.25 stays, 100.2501 is over, in both directions.
        assertNull(approved().marketDenial(market("100.15", "100.35")))
        assertEquals(MarketDenial.PRICE_MOVED, approved().marketDenial(market("100.1501", "100.3501")))
        assertNull(approved().marketDenial(market("99.65", "99.85")))
        assertEquals(MarketDenial.PRICE_MOVED, approved().marketDenial(market("99.6499", "99.8499")))
    }

    @Test fun aChangeOfCostPolicyLapsesTheApproval() {
        assertEquals(
            MarketDenial.COSTS_CHANGED,
            approved().marketDenial(market("99.90", "100.10", costs.copy(slippageBps = BigDecimal("11"))))
        )
        assertEquals(
            MarketDenial.COSTS_CHANGED,
            approved().marketDenial(market("99.90", "100.10", costs.copy(fixedFee = BigDecimal("2"))))
        )
        // Same value, different scale: not a change.
        assertNull(approved().marketDenial(market("99.90", "100.10", costs.copy(fixedFee = BigDecimal("1.00")))))
    }

    @Test fun withoutTheQuoteBasisOrTheCurrentMarketItFailsClosed() {
        assertEquals(MarketDenial.NO_BASIS, approved(basis = null).marketDenial(market("99.90", "100.10")))
        assertEquals(MarketDenial.NO_CURRENT_MARKET, approved().marketDenial(null))
    }

    @Test fun aBasisNeedsAConsistentBookAndAGuard() {
        assertThrows(IllegalArgumentException::class.java) { basis.copy(bidPrice = BigDecimal("101")) }
        assertThrows(IllegalArgumentException::class.java) { basis.copy(bidPrice = BigDecimal.ZERO) }
        assertThrows(IllegalArgumentException::class.java) { basis.copy(quoteSourceId = " ") }
        assertThrows(IllegalArgumentException::class.java) { basis.copy(maxPriceDeviationBps = BigDecimal("-1")) }
        assertThrows(IllegalArgumentException::class.java) { market("100", "99") }
    }

    @Test fun aRejectionWithoutEvaluationHasNoBasis() {
        val rejected = PreTradeDecisionRecord.rejectedWithoutEvaluation(
            "proposal-1", digest, ProposalOrigin.MANUAL, PreTradeRejectionReason.RISK_PROFILE_MISSING, now
        )
        assertNull(rejected.basis)
    }
}
