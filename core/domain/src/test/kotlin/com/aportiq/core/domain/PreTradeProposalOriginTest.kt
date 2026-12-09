package com.aportiq.core.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #287: a proposal declares its origin. A STRATEGY proposal carries its signal and every signal check applies; a MANUAL
 * one has no signal, skips only the signal checks and is still held to every risk limit (DECISIONS, 09/12/2026).
 */
class PreTradeProposalOriginTest : PreTradeEvaluatorFixture() {
    private val portfolioSnapshot = riskSnapshot.copy(profile = profile.copy(strategyId = null))

    private fun manual(
        proposal: ProposedOrder = proposal(),
        state: PreTradePortfolioState = state(),
        riskSnapshot: RiskProfileSnapshot = portfolioSnapshot
    ) = request(proposal = proposal, state = state, riskSnapshot = riskSnapshot)
        .copy(origin = ProposalOrigin.MANUAL, signal = null)

    @Test fun manualProposalWithinEveryLimitIsApprovedWithoutASignal() {
        assertEquals(PreTradeDecisionStatus.APPROVED, PreTradeRiskEvaluator.evaluate(manual()).status)
    }

    @Test fun manualProposalIsStillHeldToEveryRiskLimit() {
        assertRejected(manual(state = state(killSwitch = true)), PreTradeRejectionReason.KILL_SWITCH_ACTIVE)
        assertRejected(
            manual(proposal = proposal(orderValue = "1001")),
            PreTradeRejectionReason.ORDER_EXPOSURE_LIMIT_EXCEEDED
        )
        assertRejected(
            manual(proposal = proposal(estimatedLoss = "101")),
            PreTradeRejectionReason.TRADE_RISK_LIMIT_EXCEEDED
        )
        assertRejected(manual(state = state(dailyLoss = "190")), PreTradeRejectionReason.DAILY_LOSS_LIMIT_EXCEEDED)
        assertRejected(manual(state = state(drawdown = "0.11")), PreTradeRejectionReason.DRAWDOWN_LIMIT_EXCEEDED)
        assertRejected(manual(state = state(orders = 5)), PreTradeRejectionReason.ORDER_FREQUENCY_LIMIT_EXCEEDED)
        assertRejected(manual(state = state(latestPriceAt = 8_000L)), PreTradeRejectionReason.STALE_MARKET_DATA)
        assertRejected(
            manual(proposal = proposal(limitPrice = "101")),
            PreTradeRejectionReason.PRICE_DEVIATION_EXCEEDED
        )
    }

    @Test fun originAndSignalMustAgree() {
        val manualWithSignal = request(riskSnapshot = portfolioSnapshot).copy(origin = ProposalOrigin.MANUAL)
        val strategyWithoutSignal = request().copy(signal = null)
        val manualUnderAStrategyProfile = manual(riskSnapshot = riskSnapshot)
        for (inconsistent in listOf(manualWithSignal, strategyWithoutSignal, manualUnderAStrategyProfile)) {
            assertRejected(inconsistent, PreTradeRejectionReason.SIGNAL_ORIGIN_MISMATCH)
        }
    }

    @Test fun strategyProposalKeepsEverySignalCheck() {
        assertRejected(request(signal = signal(validUntil = now)), PreTradeRejectionReason.SIGNAL_EXPIRED)
        assertEquals(ProposalOrigin.STRATEGY, request().origin)
    }
}
