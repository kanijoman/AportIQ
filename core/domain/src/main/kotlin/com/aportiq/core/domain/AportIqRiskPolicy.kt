package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * The global risk ceilings and market policies of AportIQ, versioned in code (DECISIONS, #290). A risk profile can
 * only tighten them (`RiskProfileValidator`); changing a value is a reviewed change with its DECISIONS entry and a new
 * [VERSION]. Values are deliberately conservative for a personal portfolio.
 */
object AportIqRiskPolicy {
    const val VERSION = "aportiq-risk-policy-1"
    private const val DAY_MILLIS = 86_400_000L

    val guardrails = RiskGuardrails(
        maxRiskPerTradePct = BigDecimal("0.02"),
        maxOrderExposurePct = BigDecimal("0.25"),
        maxInstrumentExposurePct = BigDecimal("0.30"),
        maxPortfolioExposurePct = BigDecimal("1"),
        maxDailyLossPct = BigDecimal("0.05"),
        maxDrawdownPct = BigDecimal("0.30"),
        // Valuation is EOD: Friday's close must still count on Monday and after a one-day holiday. Quotes have their
        // own, much shorter limit in the quote provider.
        maxDataAgeMillis = 4 * DAY_MILLIS,
        maxPriceDeviationBps = BigDecimal("100"),
        maxOrdersPerWindow = 10,
        orderWindowMillis = DAY_MILLIS
    )

    /**
     * Estimated loss of a buy without a stop: this fraction of its value plus costs (DECISIONS, #292). With the 2 %
     * risk-per-trade ceiling, a buy can reach 20 % of equity; a sell that reduces a position only risks its costs.
     */
    val manualOrderAdverseMovePct = BigDecimal("0.10")

    /**
     * How long an APPROVED pre-trade decision authorizes the human approval of its exact payload (#294). Evaluation and
     * approval happen in one action, so this only bounds a stale decision; after it, the proposal is evaluated again.
     */
    const val DECISION_VALIDITY_MILLIS = 5 * 60_000L

    val quoteCurrencyExposure = ExposureGuardrails(maxQuoteCurrencyExposurePct = BigDecimal("0.80"))

    val marketQuality = MarketQualityGuardrails(
        policyId = "aportiq-market-quality",
        version = 1,
        sourceId = VERSION,
        expectedMarketDataSourceId = "EODHD",
        maxSpreadBps = BigDecimal("50"),
        minimumAverageDailyTradedValueBaseCurrency = BigDecimal("1000000")
    )

    /** One common cap for every class (`aportiq-1`); caps per class are pending (#16). */
    val assetClassExposure = AssetClassExposureGuardrails(
        maxExposurePct = BigDecimal("1"),
        taxonomyVersion = ASSET_CLASS_TAXONOMY_VERSION
    )

    fun snapshot(profile: RiskProfile, evaluatedAtEpochMillis: Long) = RiskProfileSnapshot(
        profile = profile,
        guardrails = guardrails,
        evaluatedAtEpochMillis = evaluatedAtEpochMillis,
        exposureGuardrails = quoteCurrencyExposure,
        marketQualityGuardrails = marketQuality,
        assetClassExposureGuardrails = assetClassExposure
    )
}
