package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Immutable record of the policy inputs used for one risk evaluation.
 *
 * RiskProfile and RiskGuardrails contain only vals and immutable value types,
 * so retaining them preserves the exact configuration without consulting
 * mutable profile collections again.
 */
data class RiskProfileSnapshot(
    val profile: RiskProfile,
    val guardrails: RiskGuardrails,
    val evaluatedAtEpochMillis: Long,
    val exposureGuardrails: ExposureGuardrails? = null,
    /** No implicit market-quality policy: callers must supply an approved, versioned policy. */
    val marketQualityGuardrails: MarketQualityGuardrails? = null,
    val assetClassExposureGuardrails: AssetClassExposureGuardrails? = null
) {
    val profileId: String
        get() = profile.profileId

    val profileVersion: Int
        get() = profile.version
}

/**
 * Resolves the most specific policy for a portfolio and strategy.
 *
 * A strategy-specific profile takes precedence over the portfolio default.
 * A matching but inactive or ambiguous strategy override blocks fallback:
 * silently applying a different policy would make the evaluation unsafe.
 */
object RiskProfileResolver {
    fun resolve(
        portfolioId: String,
        strategyId: String?,
        profiles: List<RiskProfile>,
        guardrails: RiskGuardrails?,
        evaluatedAtEpochMillis: Long,
        exposureGuardrails: ExposureGuardrails? = null,
        marketQualityGuardrails: MarketQualityGuardrails? = null,
        assetClassExposureGuardrails: AssetClassExposureGuardrails? = null
    ): RiskProfileSnapshot {
        if (portfolioId.isBlank()) {
            reject("portfolioId must not be blank")
        }
        strategyId?.let {
            if (it.isBlank()) reject("strategyId must not be blank")
        }
        if (evaluatedAtEpochMillis < 0L) {
            reject("Evaluation timestamp must not be negative")
        }

        val portfolioProfiles = profiles.filter { it.portfolioId == portfolioId }
        val strategyProfiles = if (strategyId == null) {
            emptyList()
        } else {
            portfolioProfiles.filter { it.strategyId == strategyId }
        }
        val candidates = if (strategyProfiles.isNotEmpty()) {
            strategyProfiles
        } else {
            portfolioProfiles.filter { it.strategyId == null }
        }

        if (candidates.isEmpty()) {
            reject("No risk profile matches the requested portfolio and strategy")
        }
        if (candidates.size != 1) {
            reject("Risk profile resolution is ambiguous for the requested scope")
        }

        val selected = candidates.single()
        val globalGuardrails = guardrails
            ?: reject("Global risk guardrails are required")
        RiskProfileValidator.validate(selected, globalGuardrails)

        return RiskProfileSnapshot(
            profile = selected,
            guardrails = globalGuardrails,
            evaluatedAtEpochMillis = evaluatedAtEpochMillis,
            exposureGuardrails = exposureGuardrails,
            marketQualityGuardrails = marketQualityGuardrails,
            assetClassExposureGuardrails = assetClassExposureGuardrails
        )
    }

    private fun reject(message: String): Nothing =
        throw RiskProfileValidationException(message)
}
