package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Immutable quantitative limits shared by every strategy in the application.
 * A portfolio profile may tighten these limits but must never loosen them.
 */
data class RiskGuardrails(
    val maxRiskPerTradePct: BigDecimal,
    val maxOrderExposurePct: BigDecimal,
    val maxInstrumentExposurePct: BigDecimal,
    val maxPortfolioExposurePct: BigDecimal,
    val maxDailyLossPct: BigDecimal,
    val maxDrawdownPct: BigDecimal,
    val maxDataAgeMillis: Long,
    val maxPriceDeviationBps: BigDecimal,
    val maxOrdersPerWindow: Int,
    val orderWindowMillis: Long
)

/**
 * Versioned risk policy for a portfolio and, optionally, one strategy.
 *
 * Percentages are fractions of one (0.01 = 1%). Profit target is deliberately
 * not used to calculate or relax any risk limit.
 */
data class RiskProfile(
    val profileId: String,
    val version: Int,
    val status: RiskProfileStatus,
    val portfolioId: String,
    val strategyId: String?,
    val baseCurrency: String,
    val maxRiskPerTradePct: BigDecimal,
    val maxOrderExposurePct: BigDecimal,
    val maxInstrumentExposurePct: BigDecimal,
    val maxPortfolioExposurePct: BigDecimal,
    val maxDailyLossPct: BigDecimal,
    val maxDrawdownPct: BigDecimal,
    val maxDataAgeMillis: Long,
    val maxPriceDeviationBps: BigDecimal,
    val maxOrdersPerWindow: Int,
    val orderWindowMillis: Long,
    val profitTargetPct: BigDecimal?,
    val profitTargetNetOfCosts: Boolean
)

enum class RiskProfileStatus {
    DRAFT,
    ACTIVE,
    DISABLED
}

class RiskProfileValidationException(message: String) : IllegalArgumentException(message)

/**
 * Validates activation against mandatory global guardrails.
 *
 * This is a structural policy validator, not a position-sizing or pre-trade
 * risk engine. Missing guardrails always reject activation (fail closed).
 */
object RiskProfileValidator {
    private val currencyPattern = Regex("[A-Z]{3}")
    private val zero = BigDecimal.ZERO
    private val one = BigDecimal.ONE

    fun validate(profile: RiskProfile, guardrails: RiskGuardrails?) {
        val global = guardrails ?: reject("Global risk guardrails are required")

        if (profile.status != RiskProfileStatus.ACTIVE) {
            reject("Only ACTIVE risk profiles can be validated for activation")
        }
        requireText(profile.profileId, "profileId")
        requireText(profile.portfolioId, "portfolioId")
        profile.strategyId?.let { requireText(it, "strategyId") }
        if (profile.version <= 0) reject("Profile version must be positive")
        if (!currencyPattern.matches(profile.baseCurrency)) {
            reject("Base currency must be an uppercase ISO-style three-letter code")
        }

        validateGuardrails(global)
        validatePositiveFraction(profile.maxRiskPerTradePct, "maxRiskPerTradePct")
        validatePositiveFraction(profile.maxOrderExposurePct, "maxOrderExposurePct")
        validatePositiveFraction(profile.maxInstrumentExposurePct, "maxInstrumentExposurePct")
        validatePositiveFraction(profile.maxPortfolioExposurePct, "maxPortfolioExposurePct")
        validatePositiveFraction(profile.maxDailyLossPct, "maxDailyLossPct")
        validatePositiveFraction(profile.maxDrawdownPct, "maxDrawdownPct")
        validatePositive(profile.maxDataAgeMillis, "maxDataAgeMillis")
        validateNonNegative(profile.maxPriceDeviationBps, "maxPriceDeviationBps")
        if (profile.maxOrdersPerWindow <= 0) reject("maxOrdersPerWindow must be positive")
        validatePositive(profile.orderWindowMillis, "orderWindowMillis")

        if (profile.maxRiskPerTradePct > global.maxRiskPerTradePct) {
            reject("Profile risk per trade exceeds the global guardrail")
        }
        if (profile.maxOrderExposurePct > global.maxOrderExposurePct) {
            reject("Profile order exposure exceeds the global guardrail")
        }
        if (profile.maxInstrumentExposurePct > global.maxInstrumentExposurePct) {
            reject("Profile instrument exposure exceeds the global guardrail")
        }
        if (profile.maxPortfolioExposurePct > global.maxPortfolioExposurePct) {
            reject("Profile portfolio exposure exceeds the global guardrail")
        }
        if (profile.maxDailyLossPct > global.maxDailyLossPct) {
            reject("Profile daily loss exceeds the global guardrail")
        }
        if (profile.maxDrawdownPct > global.maxDrawdownPct) {
            reject("Profile drawdown exceeds the global guardrail")
        }
        if (profile.maxDataAgeMillis > global.maxDataAgeMillis) {
            reject("Profile data age exceeds the global guardrail")
        }
        if (profile.maxPriceDeviationBps > global.maxPriceDeviationBps) {
            reject("Profile price deviation exceeds the global guardrail")
        }
        if (profile.maxOrdersPerWindow > global.maxOrdersPerWindow) {
            reject("Profile order count exceeds the global guardrail")
        }
        if (profile.orderWindowMillis != global.orderWindowMillis) {
            reject("Profile order window must match the global guardrail window")
        }

        profile.profitTargetPct?.let {
            validateNonNegative(it, "profitTargetPct")
        }
        if (!profile.profitTargetNetOfCosts) {
            reject("Profit targets must be evaluated net of estimated costs")
        }
    }

    private fun validateGuardrails(guardrails: RiskGuardrails) {
        validatePositiveFraction(guardrails.maxRiskPerTradePct, "global.maxRiskPerTradePct")
        validatePositiveFraction(guardrails.maxOrderExposurePct, "global.maxOrderExposurePct")
        validatePositiveFraction(guardrails.maxInstrumentExposurePct, "global.maxInstrumentExposurePct")
        validatePositiveFraction(guardrails.maxPortfolioExposurePct, "global.maxPortfolioExposurePct")
        validatePositiveFraction(guardrails.maxDailyLossPct, "global.maxDailyLossPct")
        validatePositiveFraction(guardrails.maxDrawdownPct, "global.maxDrawdownPct")
        validatePositive(guardrails.maxDataAgeMillis, "global.maxDataAgeMillis")
        validateNonNegative(guardrails.maxPriceDeviationBps, "global.maxPriceDeviationBps")
        if (guardrails.maxOrdersPerWindow <= 0) reject("global.maxOrdersPerWindow must be positive")
        validatePositive(guardrails.orderWindowMillis, "global.orderWindowMillis")
    }

    private fun validatePositiveFraction(value: BigDecimal, field: String) {
        if (value <= zero || value > one) {
            reject("$field must be greater than zero and at most one")
        }
    }

    private fun validateNonNegative(value: BigDecimal, field: String) {
        if (value < zero) reject("$field must not be negative")
    }

    private fun validatePositive(value: Long, field: String) {
        if (value <= 0L) reject("$field must be positive")
    }

    private fun requireText(value: String, field: String) {
        if (value.isBlank()) reject("$field must not be blank")
    }

    private fun reject(message: String): Nothing =
        throw RiskProfileValidationException(message)
}
