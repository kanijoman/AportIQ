package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

/** #290: the global ceilings and market policies are constants in code; a profile can only tighten them. */
class AportIqRiskPolicyTest : PreTradeEvaluatorFixture() {
    private val ceilings = AportIqRiskPolicy.guardrails
    private val atTheCeiling = profile.copy(
        strategyId = null,
        maxRiskPerTradePct = ceilings.maxRiskPerTradePct,
        maxOrderExposurePct = ceilings.maxOrderExposurePct,
        maxInstrumentExposurePct = ceilings.maxInstrumentExposurePct,
        maxPortfolioExposurePct = ceilings.maxPortfolioExposurePct,
        maxDailyLossPct = ceilings.maxDailyLossPct,
        maxDrawdownPct = ceilings.maxDrawdownPct,
        maxDataAgeMillis = ceilings.maxDataAgeMillis,
        maxPriceDeviationBps = ceilings.maxPriceDeviationBps,
        maxOrdersPerWindow = ceilings.maxOrdersPerWindow,
        orderWindowMillis = ceilings.orderWindowMillis
    )

    @Test fun shippedPolicyIsValidAndAttachesEveryPolicyTheEvaluatorRequires() {
        RiskProfileValidator.validate(atTheCeiling, ceilings)
        val snapshot = AportIqRiskPolicy.snapshot(atTheCeiling, evaluatedAtEpochMillis = 9_000L)

        val reasons = PreTradeRiskEvaluator.evaluate(
            request(riskSnapshot = snapshot).copy(origin = ProposalOrigin.MANUAL, signal = null)
        ).reasons

        val policyProblems = setOf(
            PreTradeRejectionReason.INVALID_RISK_PROFILE,
            PreTradeRejectionReason.MARKET_QUALITY_POLICY_MISSING,
            PreTradeRejectionReason.INVALID_MARKET_QUALITY_POLICY,
            PreTradeRejectionReason.CURRENCY_EXPOSURE_POLICY_MISSING,
            PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_POLICY_MISSING,
            PreTradeRejectionReason.INVALID_ASSET_CLASS_EXPOSURE_DATA
        )
        assertFalse("policy problems in $reasons", reasons.any { it in policyProblems })
        assertEquals(ceilings, snapshot.guardrails)
        assertEquals("EODHD", snapshot.marketQualityGuardrails?.expectedMarketDataSourceId)
    }

    @Test fun profileLooserThanAnyCeilingIsRejected() {
        val looser = mapOf(
            "Profile risk per trade exceeds the global guardrail" to
                atTheCeiling.copy(maxRiskPerTradePct = ceilings.maxRiskPerTradePct + BigDecimal("0.001")),
            "Profile daily loss exceeds the global guardrail" to
                atTheCeiling.copy(maxDailyLossPct = ceilings.maxDailyLossPct + BigDecimal("0.001")),
            "Profile drawdown exceeds the global guardrail" to
                atTheCeiling.copy(maxDrawdownPct = ceilings.maxDrawdownPct + BigDecimal("0.001"))
        )
        for ((reason, profile) in looser) {
            val failure = assertThrows(IllegalArgumentException::class.java) {
                RiskProfileValidator.validate(profile, ceilings)
            }
            assertEquals(reason, failure.message)
        }
    }
}
