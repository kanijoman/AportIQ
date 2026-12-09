package com.aportiq.core.domain

import java.math.BigDecimal

enum class ProposedOrderSide { BUY, SELL }

enum class PreTradeDecisionStatus { APPROVED, REJECTED }

/**
 * Who created the proposal, fixed by its creator (the UI or the strategy engine), never by whoever submits it.
 * A STRATEGY proposal carries its signal; a MANUAL one has none and is held to every risk limit (DECISIONS, #287).
 */
enum class ProposalOrigin { MANUAL, STRATEGY }

enum class PreTradeRejectionReason {
    INVALID_EVALUATION_TIME,
    INVALID_SIGNAL,
    SIGNAL_ORIGIN_MISMATCH,
    INVALID_RISK_PROFILE,
    SIGNAL_EXPIRED,
    SIGNAL_SCOPE_MISMATCH,
    PORTFOLIO_SCOPE_MISMATCH,
    INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH,
    UNSUPPORTED_SIGNAL_ACTION,
    SIGNAL_SIDE_MISMATCH,
    INVALID_PROPOSAL,
    ORDER_VALUE_MISMATCH,
    INVALID_PORTFOLIO_STATE,
    INVALID_MARKET_DATA,
    MARKET_DATA_SCOPE_MISMATCH,
    INVALID_PORTFOLIO_VALUATION,
    STALE_MARKET_DATA,
    STALE_PORTFOLIO_VALUATION,
    STALE_RISK_SNAPSHOT,
    CURRENCY_MISMATCH,
    KILL_SWITCH_ACTIVE,
    MARKET_CLOSED,
    PRICE_DEVIATION_EXCEEDED,
    TRADE_RISK_LIMIT_EXCEEDED,
    ORDER_EXPOSURE_LIMIT_EXCEEDED,
    INSTRUMENT_EXPOSURE_LIMIT_EXCEEDED,
    PORTFOLIO_EXPOSURE_LIMIT_EXCEEDED,
    DAILY_LOSS_LIMIT_EXCEEDED,
    DRAWDOWN_LIMIT_EXCEEDED,
    ORDER_FREQUENCY_LIMIT_EXCEEDED,
    INSUFFICIENT_CASH,
    INSUFFICIENT_POSITION,
    MARKET_QUALITY_POLICY_MISSING,
    MARKET_LIQUIDITY_DATA_MISSING,
    DUPLICATE_ORDER_STATUS_UNKNOWN,
    SPREAD_LIMIT_EXCEEDED,
    INSUFFICIENT_MARKET_LIQUIDITY,
    DUPLICATE_ORDER,
    INVALID_MARKET_QUALITY_DATA,
    INVALID_MARKET_QUALITY_POLICY,
    STALE_MARKET_QUALITY_DATA,
    MARKET_QUALITY_SOURCE_MISMATCH,
    CURRENCY_EXPOSURE_POLICY_MISSING,
    CURRENCY_EXPOSURE_DATA_MISSING,
    CURRENCY_EXPOSURE_LIMIT_EXCEEDED,
    INVALID_CURRENCY_EXPOSURE_DATA,
    ASSET_CLASS_EXPOSURE_POLICY_MISSING,
    ASSET_CLASS_CLASSIFICATION_MISSING,
    ASSET_CLASS_EXPOSURE_DATA_MISSING,
    ASSET_CLASS_EXPOSURE_LIMIT_EXCEEDED,
    INVALID_ASSET_CLASS_CLASSIFICATION,
    INVALID_ASSET_CLASS_EXPOSURE_DATA,
    /** Set by the caller, not the evaluator: no daily snapshot before the current day to measure losses (#292). */
    RISK_HISTORY_MISSING,
    /** Set by the caller: no single active risk profile applies to the proposal (#294). */
    RISK_PROFILE_MISSING
}

/** Hard global percentage limit for projected exposure grouped by listing quote currency. */
data class ExposureGuardrails(
    val maxQuoteCurrencyExposurePct: BigDecimal
)

/** Immutable market-quality policy with explicit identity, version and provenance. */
data class MarketQualityGuardrails(
    val policyId: String,
    val version: Int,
    /** Publisher/registry that supplied this policy definition. */
    val sourceId: String,
    /** Market-data source authorized to supply observations evaluated by this policy. */
    val expectedMarketDataSourceId: String,
    val maxSpreadBps: BigDecimal,
    val minimumAverageDailyTradedValueBaseCurrency: BigDecimal
)

/** Point-in-time market-quality observations; null means the provider could not establish the value. */
data class MarketQualitySnapshot(
    /** Actual provider/source that supplied these measurements. */
    val sourceId: String,
    val observedAtEpochMillis: Long,
    val spreadBps: BigDecimal?,
    val averageDailyTradedValueBaseCurrency: BigDecimal?,
    val duplicateOpenOrderExists: Boolean?
)

/**
 * A proposed order is an inert valuation input. It cannot be submitted or
 * mutate the portfolio. Monetary base-currency values must already have been
 * converted using a separately validated FX snapshot.
 */
data class ProposedOrder(
    val proposalId: String,
    val instrumentId: String,
    /** The exact listing the order targets; market data must belong to it. */
    val listingId: String,
    val side: ProposedOrderSide,
    val quantity: BigDecimal,
    val limitPrice: BigDecimal,
    /** Currency of [limitPrice] (the listing's trading currency). */
    val currency: String,
    /** Units of base currency per unit of [currency]; 1 when they are the same. */
    val fxRateToBaseCurrency: BigDecimal,
    /** Must reconcile with quantity × limitPrice × fxRateToBaseCurrency. */
    val orderValueBaseCurrency: BigDecimal,
    val estimatedCostsBaseCurrency: BigDecimal,
    val estimatedLossBaseCurrency: BigDecimal
)

/**
 * Point-in-time values prepared by the portfolio/market valuation layer.
 * All monetary exposure and cash values are expressed in baseCurrency.
 */
data class PreTradePortfolioState(
    /** Stable owner of every balance and projected exposure in this snapshot. */
    val portfolioId: String,
    val baseCurrency: String,
    val equityBaseCurrency: BigDecimal,
    val availableCashBaseCurrency: BigDecimal,
    val availableInstrumentQuantity: BigDecimal,
    /** Projected exposure after the proposal, grouped by listing quote currency and valued in base currency. */
    val projectedExposureByQuoteCurrencyBaseCurrency: Map<String, BigDecimal>?,
    /** Projected exposure after the proposal, grouped by canonical asset class and valued in base currency. */
    val projectedExposureByAssetClassBaseCurrency: Map<AssetClass, BigDecimal>?,
    val projectedInstrumentExposureBaseCurrency: BigDecimal,
    val projectedPortfolioExposureBaseCurrency: BigDecimal,
    val dailyLossBaseCurrency: BigDecimal,
    val drawdownFraction: BigDecimal,
    val ordersInWindow: Int,
    val latestMarketPrice: BigDecimal,
    /** Listing and currency of [latestMarketPrice]: a price of another listing or currency is not comparable. */
    val latestMarketPriceListingId: String,
    val latestMarketPriceCurrency: String,
    val latestMarketPriceObservedAtEpochMillis: Long,
    val valuationAsOfEpochMillis: Long,
    val killSwitchActive: Boolean,
    val marketOpen: Boolean
)

data class PreTradeEvaluationRequest(
    val origin: ProposalOrigin,
    /** Required for STRATEGY, absent for MANUAL. */
    val signal: StrategySignal?,
    val riskSnapshot: RiskProfileSnapshot,
    val proposal: ProposedOrder,
    val portfolioState: PreTradePortfolioState,
    val evaluatedAtEpochMillis: Long,
    val marketQuality: MarketQualitySnapshot? = null,
    /** Must come from a verified instrument reference, never ticker/name inference. */
    val instrumentClassification: VerifiedAssetClassification? = null
)

/** Immutable decision record; retaining the snapshot makes policy provenance auditable. */
data class PreTradeDecision(
    val proposalId: String,
    val status: PreTradeDecisionStatus,
    val reasons: List<PreTradeRejectionReason>,
    val riskSnapshot: RiskProfileSnapshot,
    val evaluatedAtEpochMillis: Long
)

/**
 * Independent, deterministic pre-trade guard. It evaluates a proposal only:
 * it never creates orders, reserves cash, writes the ledger, or calls a broker.
 *
 * Inputs such as base-currency valuations, projected exposures, estimated
 * loss, and estimated costs are supplied by upstream valuation components;
 * missing or inconsistent inputs reject the proposal. The guards live in [PreTradeRiskRules].
 */
object PreTradeRiskEvaluator {
    fun evaluate(request: PreTradeEvaluationRequest): PreTradeDecision {
        val check = PreTradeCheck(request)
        PreTradeRiskRules.all.forEach { rule -> rule(check) }
        return PreTradeDecision(
            proposalId = request.proposal.proposalId,
            status = if (check.reasons.isEmpty()) PreTradeDecisionStatus.APPROVED else PreTradeDecisionStatus.REJECTED,
            reasons = check.reasons.toList(),
            riskSnapshot = request.riskSnapshot,
            evaluatedAtEpochMillis = request.evaluatedAtEpochMillis
        )
    }
}
