package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.fail
import org.junit.Test

class RiskProfileValidatorTest {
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

    private fun validProfile() = RiskProfile(
        profileId = "balanced-eod",
        version = 1,
        status = RiskProfileStatus.ACTIVE,
        portfolioId = "portfolio-1",
        strategyId = "mean-reversion",
        baseCurrency = "EUR",
        maxRiskPerTradePct = BigDecimal("0.01"),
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
    fun acceptsCompleteActiveProfileWithinGlobalGuardrails() {
        RiskProfileValidator.validate(validProfile(), guardrails)
    }

    @Test
    fun rejectsDraftOrDisabledProfilesForActivation() {
        assertRejected(validProfile().copy(status = RiskProfileStatus.DRAFT))
        assertRejected(validProfile().copy(status = RiskProfileStatus.DISABLED))
    }

    @Test
    fun rejectsBlankIdentityAndUnsupportedVersion() {
        assertRejected(validProfile().copy(profileId = " "))
        assertRejected(validProfile().copy(portfolioId = ""))
        assertRejected(validProfile().copy(version = 0))
    }

    @Test
    fun rejectsInvalidCurrencyAndNegativeOrOutOfRangePercentages() {
        assertRejected(validProfile().copy(baseCurrency = "eur"))
        assertRejected(validProfile().copy(maxRiskPerTradePct = BigDecimal("-0.001")))
        assertRejected(validProfile().copy(maxInstrumentExposurePct = BigDecimal("1.01")))
        assertRejected(validProfile().copy(maxDrawdownPct = BigDecimal.ZERO))
    }

    @Test
    fun rejectsProfileLimitsThatAreMorePermissiveThanGlobalGuardrails() {
        assertRejected(validProfile().copy(maxRiskPerTradePct = BigDecimal("0.03")))
        assertRejected(validProfile().copy(maxOrderExposurePct = BigDecimal("0.21")))
        assertRejected(validProfile().copy(maxDailyLossPct = BigDecimal("0.04")))
        assertRejected(validProfile().copy(maxDataAgeMillis = 86_400_001))
        assertRejected(validProfile().copy(maxOrdersPerWindow = 11))
    }

    @Test
    fun rejectsInconsistentWindowAndNonPositiveDataConstraints() {
        assertRejected(validProfile().copy(orderWindowMillis = 0))
        assertRejected(validProfile().copy(maxOrdersPerWindow = 0))
        assertRejected(validProfile().copy(maxDataAgeMillis = 0))
        assertRejected(validProfile().copy(maxPriceDeviationBps = BigDecimal("-1")))
    }

    @Test
    fun profitTargetCannotRelaxRiskLimitsAndMustBeNetOfCosts() {
        RiskProfileValidator.validate(validProfile().copy(profitTargetPct = BigDecimal("0.50")), guardrails)
        assertRejected(validProfile().copy(profitTargetPct = BigDecimal("-0.01")))
        assertRejected(validProfile().copy(profitTargetNetOfCosts = false))
    }

    @Test
    fun rejectsMissingGlobalGuardrailsRatherThanFailingOpen() {
        assertRejected(validProfile(), null)
    }

    private fun assertRejected(profile: RiskProfile, limits: RiskGuardrails? = guardrails) {
        try {
            RiskProfileValidator.validate(profile, limits)
            fail("Expected invalid risk profile to be rejected")
        } catch (_: RiskProfileValidationException) {
            // Expected fail-closed validation.
        }
    }
}
