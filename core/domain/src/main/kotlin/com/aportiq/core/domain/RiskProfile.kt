package com.aportiq.core.domain

import java.math.BigDecimal

enum class RiskProfileStatus {
    DRAFT,
    ACTIVE,
    DISABLED
}

/**
 * Versioned portfolio/strategy risk configuration.
 *
 * Profit objectives are deliberately separate from risk limits: changing a
 * target can never widen the limits enforced by [GlobalRiskGuardrails].
 */
data class RiskProfile(
    val id: String,
    val version: Int,
    val status: RiskProfileStatus,
    val portfolioId: String,
    val strategyId: String,
    val baseCurrency: String,
    val riskBudgetPerTradeRatio: BigDecimal,
    val maxOrderExposureRatio: BigDecimal,
    val maxInstrumentExposureRatio: BigDecimal,
    val maxPortfolioExposureRatio: BigDecimal,
    val maxDailyLossRatio: BigDecimal,
    val maxDrawdownRatio: BigDecimal,
    val maxDataAgeMillis: Long,
    val maxPriceDeviationBasisPoints: BigDecimal,
    val profitTargetNetRatio: BigDecimal? = null
)

/**
 * Application-owned hard ceilings. Strategy/profile configuration may only
 * be at least as restrictive as these values.
 */
data class GlobalRiskGuardrails(
    val maxRiskBudgetPerTradeRatio: BigDecimal,
    val maxOrderExposureRatio: BigDecimal,
    val maxInstrumentExposureRatio: BigDecimal,
    val maxPortfolioExposureRatio: BigDecimal,
    val maxDailyLossRatio: BigDecimal,
    val maxDrawdownRatio: BigDecimal,
    val maxDataAgeMillis: Long,
    val maxPriceDeviationBasisPoints: BigDecimal
)

class RiskProfileValidationException(message: String) : IllegalArgumentException(message)

object RiskProfileValidator {
    private val currencyPattern = Regex("[A-Z]{3}")

    fun validate(profile: RiskProfile, guardrails: GlobalRiskGuardrails) {
        requireText(profile.id, "id")
        requireText(profile.portfolioId, "portfolioId")
        requireText(profile.strategyId, "strategyId")
        if (profile.version < 1) reject("Profile version must be positive")
        if (profile.status != RiskProfileStatus.ACTIVE) {
            reject("Only ACTIVE risk profiles may be used for evaluation")
        }
        if (!currencyPattern.matches(profile.baseCurrency)) {
            reject("Base currency must be an uppercase ISO-style three-letter code")
        }

        validateRatio(profile.riskBudgetPerTradeRatio, "riskBudgetPerTradeRatio")
        validateRatio(profile.maxOrderExposureRatio, "maxOrderExposureRatio")
        validateRatio(profile.maxInstrumentExposureRatio, "maxInstrumentExposureRatio")
        validateRatio(profile.maxPortfolioExposureRatio, "maxPortfolioExposureRatio")
        validateRatio(profile.maxDailyLossRatio, "maxDailyLossRatio")
        validateRatio(profile.maxDrawdownRatio, "maxDrawdownRatio")
        if (profile.maxDataAgeMillis <= 0L) reject("maxDataAgeMillis must be positive")
        if (profile.maxPriceDeviationBasisPoints.signum() < 0) {
            reject("maxPriceDeviationBasisPoints must not be negative")
        }
        profile.profitTargetNetRatio?.let {
            if (it.signum() <= 0) reject("profitTargetNetRatio must be positive when configured")
        }

        validateRatio(guardrails.maxRiskBudgetPerTradeRatio, "global.maxRiskBudgetPerTradeRatio")
        validateRatio(guardrails.maxOrderExposureRatio, "global.maxOrderExposureRatio")
        validateRatio(guardrails.maxInstrumentExposureRatio, "global.maxInstrumentExposureRatio")
        validateRatio(guardrails.maxPortfolioExposureRatio, "global.maxPortfolioExposureRatio")
        validateRatio(guardrails.maxDailyLossRatio, "global.maxDailyLossRatio")
        validateRatio(guardrails.maxDrawdownRatio, "global.maxDrawdownRatio")
        if (guardrails.maxDataAgeMillis <= 0L) reject("global.maxDataAgeMillis must be positive")
        if (guardrails.maxPriceDeviationBasisPoints.signum() < 0) {
            reject("global.maxPriceDeviationBasisPoints must not be negative")
        }

        requireAtMost(
            profile.riskBudgetPerTradeRatio,
            guardrails.maxRiskBudgetPerTradeRatio,
            "riskBudgetPerTradeRatio"
        )
        requireAtMost(profile.maxOrderExposureRatio, guardrails.maxOrderExposureRatio, "maxOrderExposureRatio")
        requireAtMost(
            profile.maxInstrumentExposureRatio,
            guardrails.maxInstrumentExposureRatio,
            "maxInstrumentExposureRatio"
        )
        requireAtMost(
            profile.maxPortfolioExposureRatio,
            guardrails.maxPortfolioExposureRatio,
            "maxPortfolioExposureRatio"
        )
        requireAtMost(profile.maxDailyLossRatio, guardrails.maxDailyLossRatio, "maxDailyLossRatio")
        requireAtMost(profile.maxDrawdownRatio, guardrails.maxDrawdownRatio, "maxDrawdownRatio")
        if (profile.maxDataAgeMillis > guardrails.maxDataAgeMillis) {
            reject("maxDataAgeMillis exceeds the global guardrail")
        }
        requireAtMost(
            profile.maxPriceDeviationBasisPoints,
            guardrails.maxPriceDeviationBasisPoints,
            "maxPriceDeviationBasisPoints"
        )
    }

    private fun validateRatio(value: BigDecimal, field: String) {
        if (value.signum() <= 0 || value.compareTo(BigDecimal.ONE) > 0) {
            reject("$field must be greater than zero and no greater than one")
        }
    }

    private fun requireAtMost(value: BigDecimal, maximum: BigDecimal, field: String) {
        if (value.compareTo(maximum) > 0) reject("$field exceeds the global guardrail")
    }

    private fun requireText(value: String, field: String) {
        if (value.isBlank()) reject("$field must not be blank")
    }

    private fun reject(message: String): Nothing =
        throw RiskProfileValidationException(message)
}
