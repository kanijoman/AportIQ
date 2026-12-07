package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class RiskProfileResolverTest {
    private val guardrails = RiskGuardrails(
        maxRiskPerTradePct = BigDecimal("0.02"),
        maxOrderExposurePct = BigDecimal("0.20"),
        maxInstrumentExposurePct = BigDecimal("0.25"),
        maxPortfolioExposurePct = BigDecimal("0.80"),
        maxDailyLossPct = BigDecimal("0.03"),
        maxDrawdownPct = BigDecimal("0.15"),
        maxDataAgeMillis = 86_400_000,
        maxPriceDeviationBps = BigDecimal("50"),
        maxOrdersPerWindow = 10,
        orderWindowMillis = 86_400_000
    )

    private fun profile(
        id: String,
        version: Int = 1,
        strategyId: String? = null,
        status: RiskProfileStatus = RiskProfileStatus.ACTIVE,
        maxRiskPerTradePct: String = "0.01"
    ) = RiskProfile(
        profileId = id,
        version = version,
        status = status,
        portfolioId = "portfolio-1",
        strategyId = strategyId,
        baseCurrency = "EUR",
        maxRiskPerTradePct = BigDecimal(maxRiskPerTradePct),
        maxOrderExposurePct = BigDecimal("0.10"),
        maxInstrumentExposurePct = BigDecimal("0.15"),
        maxPortfolioExposurePct = BigDecimal("0.60"),
        maxDailyLossPct = BigDecimal("0.02"),
        maxDrawdownPct = BigDecimal("0.10"),
        maxDataAgeMillis = 3_600_000,
        maxPriceDeviationBps = BigDecimal("25"),
        maxOrdersPerWindow = 5,
        orderWindowMillis = 86_400_000,
        profitTargetPct = BigDecimal("0.04"),
        profitTargetNetOfCosts = true
    )

    @Test
    fun prefersStrategyProfileAndCapturesItsExactVersion() {
        val portfolioProfile = profile("portfolio-default", version = 3)
        val strategyProfile = profile("mean-reversion-v2", version = 2, strategyId = "mean-reversion")

        val snapshot = RiskProfileResolver.resolve(
            portfolioId = "portfolio-1",
            strategyId = "mean-reversion",
            profiles = listOf(portfolioProfile, strategyProfile),
            guardrails = guardrails,
            evaluatedAtEpochMillis = 1_800_000_000_000
        )

        assertSame(strategyProfile, snapshot.profile)
        assertEquals(2, snapshot.profileVersion)
        assertEquals("mean-reversion-v2", snapshot.profileId)
        assertEquals(1_800_000_000_000, snapshot.evaluatedAtEpochMillis)
    }

    @Test
    fun fallsBackToPortfolioProfileWhenNoStrategyOverrideExists() {
        val defaultProfile = profile("portfolio-default", version = 4)

        val snapshot = RiskProfileResolver.resolve(
            portfolioId = "portfolio-1",
            strategyId = "trend-following",
            profiles = listOf(defaultProfile, profile("other-strategy", strategyId = "mean-reversion")),
            guardrails = guardrails,
            evaluatedAtEpochMillis = 123L
        )

        assertSame(defaultProfile, snapshot.profile)
        assertEquals(4, snapshot.profileVersion)
    }

    @Test
    fun rejectsWhenNoProfileMatchesTheRequestedPortfolioAndStrategy() {
        assertRejected {
            RiskProfileResolver.resolve(
                portfolioId = "portfolio-1",
                strategyId = "mean-reversion",
                profiles = listOf(profile("other-portfolio").copy(portfolioId = "portfolio-2")),
                guardrails = guardrails,
                evaluatedAtEpochMillis = 123L
            )
        }
    }

    @Test
    fun rejectsAmbiguousStrategyOverridesInsteadOfChoosingOne() {
        assertRejected {
            RiskProfileResolver.resolve(
                portfolioId = "portfolio-1",
                strategyId = "mean-reversion",
                profiles = listOf(
                    profile("strategy-v1", version = 1, strategyId = "mean-reversion"),
                    profile("strategy-v2", version = 2, strategyId = "mean-reversion")
                ),
                guardrails = guardrails,
                evaluatedAtEpochMillis = 123L
            )
        }
    }

    @Test
    fun rejectsDisabledSpecificOverrideInsteadOfFallingBackToPortfolioDefault() {
        assertRejected {
            RiskProfileResolver.resolve(
                portfolioId = "portfolio-1",
                strategyId = "mean-reversion",
                profiles = listOf(
                    profile("portfolio-default"),
                    profile(
                        "disabled-strategy",
                        strategyId = "mean-reversion",
                        status = RiskProfileStatus.DISABLED
                    )
                ),
                guardrails = guardrails,
                evaluatedAtEpochMillis = 123L
            )
        }
    }

    @Test
    fun validatesTheSelectedProfileAgainstMandatoryGlobalGuardrails() {
        assertRejected {
            RiskProfileResolver.resolve(
                portfolioId = "portfolio-1",
                strategyId = null,
                profiles = listOf(profile("too-permissive", maxRiskPerTradePct = "0.03")),
                guardrails = guardrails,
                evaluatedAtEpochMillis = 123L
            )
        }
    }

    @Test
    fun rejectsNegativeEvaluationTimestamp() {
        assertRejected {
            RiskProfileResolver.resolve(
                portfolioId = "portfolio-1",
                strategyId = null,
                profiles = listOf(profile("portfolio-default")),
                guardrails = guardrails,
                evaluatedAtEpochMillis = -1L
            )
        }
    }

    @Test
    fun doesNotInventMarketQualityPolicyWhenResolverReceivesNoExplicitPolicy() {
        val snapshot = RiskProfileResolver.resolve(
            portfolioId = "portfolio-1",
            strategyId = null,
            profiles = listOf(profile("portfolio-default")),
            guardrails = guardrails,
            evaluatedAtEpochMillis = 456L
        )
        assertNull(snapshot.marketQualityGuardrails)
    }

    @Test
    fun snapshotRetainsExplicitVersionedMarketQualityPolicy() {
        val policy = MarketQualityGuardrails(
            policyId = "market-quality-eu-v1",
            version = 1,
            sourceId = "risk-policy-registry",
            expectedMarketDataSourceId = "exchange-feed",
            maxSpreadBps = BigDecimal("20"),
            minimumAverageDailyTradedValueBaseCurrency = BigDecimal("50000")
        )
        val snapshot = RiskProfileResolver.resolve(
            portfolioId = "portfolio-1",
            strategyId = null,
            profiles = listOf(profile("portfolio-default")),
            guardrails = guardrails,
            evaluatedAtEpochMillis = 456L,
            marketQualityGuardrails = policy
        )
        assertEquals(policy, snapshot.marketQualityGuardrails)
    }

    @Test
    fun snapshotRetainsTheGuardrailValuesUsedForTheEvaluation() {
        val snapshot = RiskProfileResolver.resolve(
            portfolioId = "portfolio-1",
            strategyId = null,
            profiles = listOf(profile("portfolio-default")),
            guardrails = guardrails,
            evaluatedAtEpochMillis = 456L
        )

        assertEquals(guardrails, snapshot.guardrails)
        assertEquals(BigDecimal("0.02"), snapshot.guardrails.maxRiskPerTradePct)
    }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected risk profile resolution to reject the request")
        } catch (_: RiskProfileValidationException) {
            // Expected fail-closed resolution.
        }
    }
}
