package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.fail
import org.junit.Test

class RiskProfileValidatorTest {
    private fun d(value: String) = BigDecimal(value)

    private fun validProfile() = RiskProfile(
        id = "profile-balanced",
        version = 1,
        status = RiskProfileStatus.ACTIVE,
        portfolioId = "portfolio-1",
        strategyId = "strategy-1",
        baseCurrency = "EUR",
        riskBudgetPerTradeRatio = d("0.01"),
        maxOrderExposureRatio = d("0.10"),
        maxInstrumentExposureRatio = d("0.20"),
        maxPortfolioExposureRatio = d("0.80"),
        maxDailyLossRatio = d("0.03"),
        maxDrawdownRatio = d("0.15"),
        maxDataAgeMillis = 86_400_000,
        maxPriceDeviationBasisPoints = d("50"),
        profitTargetNetRatio = d("0.05")
    )

    private fun validGuardrails() = GlobalRiskGuardrails(
        maxRiskBudgetPerTradeRatio = d("0.02"),
        maxOrderExposureRatio = d("0.20"),
        maxInstrumentExposureRatio = d("0.30"),
        maxPortfolioExposureRatio = d("0.90"),
        maxDailyLossRatio = d("0.05"),
        maxDrawdownRatio = d("0.20"),
        maxDataAgeMillis = 172_800_000,
        maxPriceDeviationBasisPoints = d("100")
    )

    @Test
    fun acceptsActiveVersionedProfileWithinGlobalGuardrails() {
        RiskProfileValidator.validate(validProfile(), validGuardrails())
    }

    @Test
    fun rejectsMissingIdentityUnsupportedVersionOrInvalidCurrency() {
        assertRejected(validProfile().copy(id = " "))
        assertRejected(validProfile().copy(portfolioId = ""))
        assertRejected(validProfile().copy(version = 0))
        assertRejected(validProfile().copy(baseCurrency = "eur"))
        assertRejected(validProfile().copy(baseCurrency = "EURO"))
    }

    @Test
    fun rejectsDraftAndDisabledProfilesForEvaluation() {
        assertRejected(validProfile().copy(status = RiskProfileStatus.DRAFT))
        assertRejected(validProfile().copy(status = RiskProfileStatus.DISABLED))
    }

    @Test
    fun rejectsRatiosOutsideZeroToOneAndNonPositiveDataAge() {
        assertRejected(validProfile().copy(riskBudgetPerTradeRatio = d("0")))
        assertRejected(validProfile().copy(riskBudgetPerTradeRatio = d("-0.01")))
        assertRejected(validProfile().copy(maxPortfolioExposureRatio = d("1.01")))
        assertRejected(validProfile().copy(maxDrawdownRatio = d("-0.01")))
        assertRejected(validProfile().copy(maxDataAgeMillis = 0))
        assertRejected(validProfile().copy(maxPriceDeviationBasisPoints = d("-1")))
    }

    @Test
    fun rejectsAnyProfileLimitThatIsMorePermissiveThanGlobalGuardrails() {
        val profile = validProfile()
        val guardrails = validGuardrails()
        assertRejected(profile.copy(riskBudgetPerTradeRatio = d("0.03")), guardrails)
        assertRejected(profile.copy(maxOrderExposureRatio = d("0.21")), guardrails)
        assertRejected(profile.copy(maxInstrumentExposureRatio = d("0.31")), guardrails)
        assertRejected(profile.copy(maxPortfolioExposureRatio = d("0.91")), guardrails)
        assertRejected(profile.copy(maxDailyLossRatio = d("0.06")), guardrails)
        assertRejected(profile.copy(maxDrawdownRatio = d("0.21")), guardrails)
        assertRejected(profile.copy(maxDataAgeMillis = 172_800_001), guardrails)
        assertRejected(profile.copy(maxPriceDeviationBasisPoints = d("100.01")), guardrails)
    }

    @Test
    fun profitTargetDoesNotPermitRelaxingRiskLimits() {
        val aggressiveTarget = validProfile().copy(profitTargetNetRatio = d("5.00"))
        assertRejected(
            aggressiveTarget.copy(maxDailyLossRatio = d("0.06")),
            validGuardrails()
        )
        RiskProfileValidator.validate(aggressiveTarget, validGuardrails())
    }

    private fun assertRejected(
        profile: RiskProfile,
        guardrails: GlobalRiskGuardrails = validGuardrails()
    ) {
        try {
            RiskProfileValidator.validate(profile, guardrails)
            fail("Expected invalid risk profile to be rejected")
        } catch (_: RiskProfileValidationException) {
            // Expected fail-closed validation.
        }
    }
}
