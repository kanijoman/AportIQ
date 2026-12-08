package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext

enum class ProposedOrderSide { BUY, SELL }

enum class PreTradeDecisionStatus { APPROVED, REJECTED }

enum class PreTradeRejectionReason {
    INVALID_EVALUATION_TIME,
    INVALID_SIGNAL,
    INVALID_MANUAL_INTENT,
    MANUAL_INTENT_EXPIRED,
    MANUAL_INTENT_STRATEGY_SCOPE_MISMATCH,
    SIGNAL_EXPIRED,
    SIGNAL_SCOPE_MISMATCH,
    PORTFOLIO_SCOPE_MISMATCH,
    INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH,
    UNSUPPORTED_SIGNAL_ACTION,
    SIGNAL_SIDE_MISMATCH,
    INVALID_PROPOSAL,
    INVALID_PORTFOLIO_STATE,
    INVALID_MARKET_DATA,
    INVALID_PORTFOLIO_VALUATION,
    STALE_MARKET_DATA,
    STALE_PORTFOLIO_VALUATION,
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
    INVALID_ASSET_CLASS_EXPOSURE_DATA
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
    val side: ProposedOrderSide,
    val quantity: BigDecimal,
    val limitPrice: BigDecimal,
    val currency: String,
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
    val latestMarketPriceObservedAtEpochMillis: Long,
    val valuationAsOfEpochMillis: Long,
    val killSwitchActive: Boolean,
    val marketOpen: Boolean
)

/**
 * Closed set of valid origins for a pre-trade evaluation. The type system
 * requires callers to choose exactly one real origin.
 */
sealed interface PreTradeIntent

data class StrategySignalTradeIntent(val signal: StrategySignal) : PreTradeIntent

/**
 * Explicit user-originated trade request. It is not a strategy signal and
 * carries no invented strategy/evaluation identifiers.
 */
data class ManualTradeIntent(
    val intentId: String,
    val portfolioId: String,
    val instrumentId: String,
    val side: ProposedOrderSide,
    val createdAtEpochMillis: Long,
    val validUntilEpochMillis: Long,
    val referencePrice: BigDecimal,
    val currency: String,
    val priceObservedAtEpochMillis: Long,
    val rationale: String
) : PreTradeIntent

data class PreTradeEvaluationRequest(
    val intent: PreTradeIntent,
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
 * missing or inconsistent inputs reject the proposal.
 */
object PreTradeRiskEvaluator {
    private val zero = BigDecimal.ZERO
    private val one = BigDecimal.ONE
    private val tenThousand = BigDecimal("10000")
    private val currencyPattern = Regex("[A-Z]{3}")
    private val mathContext = MathContext.DECIMAL128

    fun evaluate(request: PreTradeEvaluationRequest): PreTradeDecision {
        val reasons = linkedSetOf<PreTradeRejectionReason>()
        val signal = (request.intent as? StrategySignalTradeIntent)?.signal
        val manualIntent = request.intent as? ManualTradeIntent
        val intentPortfolioId = signal?.portfolioId ?: manualIntent?.portfolioId.orEmpty()
        val intentInstrumentId = signal?.instrumentId ?: manualIntent?.instrumentId.orEmpty()
        val intentCurrency = signal?.currency ?: manualIntent?.currency.orEmpty()
        val intentReferencePrice = signal?.referencePrice ?: manualIntent?.referencePrice ?: zero
        val intentPriceObservedAt = signal?.priceObservedAtEpochMillis
            ?: manualIntent?.priceObservedAtEpochMillis ?: -1L
        val intentSide = when {
            signal != null -> when (signal.action) {
                SignalAction.BUY -> ProposedOrderSide.BUY
                SignalAction.SELL -> ProposedOrderSide.SELL
                SignalAction.HOLD -> null
            }
            else -> manualIntent?.side
        }
        val snapshot = request.riskSnapshot
        val profile = snapshot.profile
        val proposal = request.proposal
        val state = request.portfolioState
        val now = request.evaluatedAtEpochMillis

        if (now < 0L || snapshot.evaluatedAtEpochMillis < 0L || now < snapshot.evaluatedAtEpochMillis) {
            reasons += PreTradeRejectionReason.INVALID_EVALUATION_TIME
        }

        if (signal != null) {
            try {
                StrategySignalValidator.validate(signal)
            } catch (_: IllegalArgumentException) {
                reasons += PreTradeRejectionReason.INVALID_SIGNAL
            }
        }
        manualIntent?.let { intent ->
            if (intent.intentId.isBlank() || intent.portfolioId.isBlank() ||
                intent.instrumentId.isBlank() || intent.rationale.isBlank() ||
                intent.createdAtEpochMillis < 0L ||
                intent.validUntilEpochMillis <= intent.createdAtEpochMillis ||
                intent.referencePrice <= zero ||
                !currencyPattern.matches(intent.currency) ||
                intent.priceObservedAtEpochMillis < 0L ||
                intent.priceObservedAtEpochMillis > intent.createdAtEpochMillis
            ) {
                reasons += PreTradeRejectionReason.INVALID_MANUAL_INTENT
            }
            if (intent.createdAtEpochMillis > now) reasons += PreTradeRejectionReason.INVALID_MANUAL_INTENT
            if (now >= intent.validUntilEpochMillis) reasons += PreTradeRejectionReason.MANUAL_INTENT_EXPIRED
            if (profile.strategyId != null) reasons += PreTradeRejectionReason.MANUAL_INTENT_STRATEGY_SCOPE_MISMATCH
        }
        try {
            RiskProfileValidator.validate(profile, snapshot.guardrails)
        } catch (_: IllegalArgumentException) {
            reasons += PreTradeRejectionReason.INVALID_SIGNAL
        }

        if (signal != null) {
            if (signal.generatedAtEpochMillis > now) reasons += PreTradeRejectionReason.INVALID_SIGNAL
            if (now >= signal.validUntilEpochMillis) reasons += PreTradeRejectionReason.SIGNAL_EXPIRED
            if (profile.strategyId != null && signal.strategyId != profile.strategyId) {
                reasons += PreTradeRejectionReason.SIGNAL_SCOPE_MISMATCH
            }
            if (signal.action == SignalAction.HOLD) reasons += PreTradeRejectionReason.UNSUPPORTED_SIGNAL_ACTION
        }
        if (intentPortfolioId != profile.portfolioId || intentInstrumentId != proposal.instrumentId) {
            reasons += PreTradeRejectionReason.SIGNAL_SCOPE_MISMATCH
        }
        if (intentSide != null && proposal.side != intentSide) {
            reasons += PreTradeRejectionReason.SIGNAL_SIDE_MISMATCH
        }

        if (proposal.proposalId.isBlank() || proposal.instrumentId.isBlank() ||
            proposal.quantity <= zero || proposal.limitPrice <= zero ||
            !currencyPattern.matches(proposal.currency) ||
            proposal.orderValueBaseCurrency <= zero ||
            proposal.estimatedCostsBaseCurrency < zero ||
            proposal.estimatedLossBaseCurrency <= zero
        ) {
            reasons += PreTradeRejectionReason.INVALID_PROPOSAL
        }

        if (state.portfolioId.isBlank() ||
            !currencyPattern.matches(state.baseCurrency) ||
            state.equityBaseCurrency <= zero ||
            state.availableCashBaseCurrency < zero ||
            state.availableInstrumentQuantity < zero ||
            state.projectedInstrumentExposureBaseCurrency < zero ||
            state.projectedPortfolioExposureBaseCurrency < zero ||
            state.dailyLossBaseCurrency < zero ||
            state.drawdownFraction < zero || state.drawdownFraction > one ||
            state.ordersInWindow < 0
        ) {
            reasons += PreTradeRejectionReason.INVALID_PORTFOLIO_STATE
        }

        if (state.latestMarketPrice <= zero || state.latestMarketPriceObservedAtEpochMillis < 0L ||
            state.latestMarketPriceObservedAtEpochMillis > now
        ) {
            reasons += PreTradeRejectionReason.INVALID_MARKET_DATA
        }
        if (state.valuationAsOfEpochMillis < 0L || state.valuationAsOfEpochMillis > now) {
            reasons += PreTradeRejectionReason.INVALID_PORTFOLIO_VALUATION
        }

        if (state.portfolioId.isNotBlank() && state.portfolioId != profile.portfolioId) {
            reasons += PreTradeRejectionReason.PORTFOLIO_SCOPE_MISMATCH
        }

        if (profile.baseCurrency != state.baseCurrency ||
            proposal.currency != intentCurrency
        ) {
            reasons += PreTradeRejectionReason.CURRENCY_MISMATCH
        }

        if (state.killSwitchActive) reasons += PreTradeRejectionReason.KILL_SWITCH_ACTIVE
        if (!state.marketOpen) reasons += PreTradeRejectionReason.MARKET_CLOSED

        val marketPolicy = snapshot.marketQualityGuardrails
        if (marketPolicy == null) {
            reasons += PreTradeRejectionReason.MARKET_QUALITY_POLICY_MISSING
        } else if (marketPolicy.policyId.isBlank() ||
            marketPolicy.version <= 0 ||
            marketPolicy.sourceId.isBlank() ||
            marketPolicy.expectedMarketDataSourceId.isBlank() ||
            marketPolicy.maxSpreadBps < zero ||
            marketPolicy.minimumAverageDailyTradedValueBaseCurrency <= zero
        ) {
            reasons += PreTradeRejectionReason.INVALID_MARKET_QUALITY_POLICY
        }

        val quality = request.marketQuality
        if (quality == null) {
            reasons += PreTradeRejectionReason.MARKET_LIQUIDITY_DATA_MISSING
            reasons += PreTradeRejectionReason.DUPLICATE_ORDER_STATUS_UNKNOWN
        } else {
            val spread = quality.spreadBps
            val tradedValue = quality.averageDailyTradedValueBaseCurrency
            if (quality.sourceId.isBlank() || quality.observedAtEpochMillis < 0L ||
                quality.observedAtEpochMillis > now
            ) {
                reasons += PreTradeRejectionReason.INVALID_MARKET_QUALITY_DATA
            } else if (now - quality.observedAtEpochMillis > maxOf(0L, minOf(profile.maxDataAgeMillis, snapshot.guardrails.maxDataAgeMillis))) {
                reasons += PreTradeRejectionReason.STALE_MARKET_QUALITY_DATA
            }
            if (marketPolicy != null && marketPolicy.expectedMarketDataSourceId.isNotBlank() &&
                quality.sourceId != marketPolicy.expectedMarketDataSourceId
            ) {
                reasons += PreTradeRejectionReason.MARKET_QUALITY_SOURCE_MISMATCH
            }
            if (spread == null || tradedValue == null || spread < zero || tradedValue < zero) {
                reasons += PreTradeRejectionReason.MARKET_LIQUIDITY_DATA_MISSING
                if ((spread != null && spread < zero) || (tradedValue != null && tradedValue < zero)) {
                    reasons += PreTradeRejectionReason.INVALID_MARKET_QUALITY_DATA
                }
            }
            if (quality.duplicateOpenOrderExists == null) {
                reasons += PreTradeRejectionReason.DUPLICATE_ORDER_STATUS_UNKNOWN
            } else if (quality.duplicateOpenOrderExists) {
                reasons += PreTradeRejectionReason.DUPLICATE_ORDER
            }
            if (marketPolicy != null && spread != null && spread >= zero &&
                spread > marketPolicy.maxSpreadBps
            ) {
                reasons += PreTradeRejectionReason.SPREAD_LIMIT_EXCEEDED
            }
            if (marketPolicy != null && tradedValue != null && tradedValue >= zero &&
                tradedValue < marketPolicy.minimumAverageDailyTradedValueBaseCurrency
            ) {
                reasons += PreTradeRejectionReason.INSUFFICIENT_MARKET_LIQUIDITY
            }
        }

        val maxAge = minOf(profile.maxDataAgeMillis, snapshot.guardrails.maxDataAgeMillis)
        if (isTimestampValid(state.latestMarketPriceObservedAtEpochMillis, now) &&
            now - state.latestMarketPriceObservedAtEpochMillis > maxAge
        ) {
            reasons += PreTradeRejectionReason.STALE_MARKET_DATA
        }
        if (isTimestampValid(intentPriceObservedAt, now) &&
            now - intentPriceObservedAt > maxAge
        ) {
            reasons += PreTradeRejectionReason.STALE_MARKET_DATA
        }
        if (isTimestampValid(state.valuationAsOfEpochMillis, now) &&
            now - state.valuationAsOfEpochMillis > maxAge
        ) {
            reasons += PreTradeRejectionReason.STALE_PORTFOLIO_VALUATION
        }

        val maxDeviation = minOfDecimal(
            profile.maxPriceDeviationBps,
            snapshot.guardrails.maxPriceDeviationBps
        )
        if (state.latestMarketPrice > zero && intentReferencePrice > zero &&
            exceedsDeviation(state.latestMarketPrice, intentReferencePrice, maxDeviation)
        ) {
            reasons += PreTradeRejectionReason.PRICE_DEVIATION_EXCEEDED
        }
        if (state.latestMarketPrice > zero && proposal.limitPrice > zero &&
            exceedsDeviation(proposal.limitPrice, state.latestMarketPrice, maxDeviation)
        ) {
            reasons += PreTradeRejectionReason.PRICE_DEVIATION_EXCEEDED
        }

        val exposurePolicy = snapshot.exposureGuardrails
        if (exposurePolicy == null) {
            reasons += PreTradeRejectionReason.CURRENCY_EXPOSURE_POLICY_MISSING
        } else if (exposurePolicy.maxQuoteCurrencyExposurePct <= zero ||
            exposurePolicy.maxQuoteCurrencyExposurePct > one
        ) {
            reasons += PreTradeRejectionReason.INVALID_CURRENCY_EXPOSURE_DATA
        }

        val quoteCurrencyExposure = state.projectedExposureByQuoteCurrencyBaseCurrency
        if (quoteCurrencyExposure == null) {
            reasons += PreTradeRejectionReason.CURRENCY_EXPOSURE_DATA_MISSING
        } else {
            if (quoteCurrencyExposure.any { (currency, value) ->
                    !currencyPattern.matches(currency) || value < zero
                }) {
                reasons += PreTradeRejectionReason.INVALID_CURRENCY_EXPOSURE_DATA
            }
            val projectedExposure = quoteCurrencyExposure[proposal.currency]
            if (projectedExposure == null) {
                reasons += PreTradeRejectionReason.CURRENCY_EXPOSURE_DATA_MISSING
            } else if (projectedExposure >= zero &&
                state.equityBaseCurrency > zero && exposurePolicy != null &&
                exposurePolicy.maxQuoteCurrencyExposurePct > zero &&
                exposurePolicy.maxQuoteCurrencyExposurePct <= one &&
                projectedExposure > state.equityBaseCurrency.multiply(exposurePolicy.maxQuoteCurrencyExposurePct)
            ) {
                reasons += PreTradeRejectionReason.CURRENCY_EXPOSURE_LIMIT_EXCEEDED
            }
        }

        val assetClassPolicy = snapshot.assetClassExposureGuardrails
        if (assetClassPolicy == null) {
            reasons += PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_POLICY_MISSING
        } else if (assetClassPolicy.maxExposurePct <= zero ||
            assetClassPolicy.maxExposurePct > one ||
            assetClassPolicy.taxonomyVersion != ASSET_CLASS_TAXONOMY_VERSION
        ) {
            reasons += PreTradeRejectionReason.INVALID_ASSET_CLASS_EXPOSURE_DATA
        }

        val classification = request.instrumentClassification
        if (classification == null) {
            reasons += PreTradeRejectionReason.ASSET_CLASS_CLASSIFICATION_MISSING
        } else if (classification.instrumentId.isBlank() ||
            classification.sourceId.isBlank() ||
            classification.taxonomyVersion != ASSET_CLASS_TAXONOMY_VERSION ||
            classification.verifiedAtEpochMillis < 0L ||
            classification.verifiedAtEpochMillis > now ||
            now - classification.verifiedAtEpochMillis > maxAge ||
            (assetClassPolicy != null && classification.taxonomyVersion != assetClassPolicy.taxonomyVersion)
        ) {
            reasons += PreTradeRejectionReason.INVALID_ASSET_CLASS_CLASSIFICATION
        } else if (classification.instrumentId != proposal.instrumentId) {
            reasons += PreTradeRejectionReason.INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH
        }

        val assetClassExposure = state.projectedExposureByAssetClassBaseCurrency
        if (assetClassExposure == null) {
            reasons += PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_DATA_MISSING
        } else if (assetClassExposure.keys != AssetClass.values().toSet()) {
            // Require a complete breakdown: omitted classes must not hide existing concentration.
            reasons += PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_DATA_MISSING
        } else if (assetClassExposure.values.any { it < zero }) {
            reasons += PreTradeRejectionReason.INVALID_ASSET_CLASS_EXPOSURE_DATA
        } else if (assetClassPolicy != null &&
            assetClassPolicy.maxExposurePct > zero &&
            assetClassPolicy.maxExposurePct <= one &&
            state.equityBaseCurrency > zero &&
            assetClassExposure.values.any { exposure ->
                exposure > state.equityBaseCurrency.multiply(assetClassPolicy.maxExposurePct)
            }
        ) {
            // A proposal in one class must not proceed while any class is already over its hard cap.
            reasons += PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_LIMIT_EXCEEDED
        }

        if (state.equityBaseCurrency > zero) {
            val equity = state.equityBaseCurrency
            if (proposal.estimatedLossBaseCurrency >= zero &&
                proposal.estimatedLossBaseCurrency > equity.multiply(profile.maxRiskPerTradePct)
            ) {
                reasons += PreTradeRejectionReason.TRADE_RISK_LIMIT_EXCEEDED
            }
            if (proposal.orderValueBaseCurrency > zero &&
                proposal.orderValueBaseCurrency > equity.multiply(profile.maxOrderExposurePct)
            ) {
                reasons += PreTradeRejectionReason.ORDER_EXPOSURE_LIMIT_EXCEEDED
            }
            if (state.projectedInstrumentExposureBaseCurrency >= zero &&
                state.projectedInstrumentExposureBaseCurrency > equity.multiply(profile.maxInstrumentExposurePct)
            ) {
                reasons += PreTradeRejectionReason.INSTRUMENT_EXPOSURE_LIMIT_EXCEEDED
            }
            if (state.projectedPortfolioExposureBaseCurrency >= zero &&
                state.projectedPortfolioExposureBaseCurrency > equity.multiply(profile.maxPortfolioExposurePct)
            ) {
                reasons += PreTradeRejectionReason.PORTFOLIO_EXPOSURE_LIMIT_EXCEEDED
            }
            val dailyLossLimit = equity.multiply(profile.maxDailyLossPct)
            if (state.dailyLossBaseCurrency >= zero && proposal.estimatedLossBaseCurrency >= zero &&
                state.dailyLossBaseCurrency.add(proposal.estimatedLossBaseCurrency) > dailyLossLimit
            ) {
                reasons += PreTradeRejectionReason.DAILY_LOSS_LIMIT_EXCEEDED
            }
        }

        if (state.drawdownFraction >= zero && state.drawdownFraction > profile.maxDrawdownPct) {
            reasons += PreTradeRejectionReason.DRAWDOWN_LIMIT_EXCEEDED
        }
        if (state.ordersInWindow >= profile.maxOrdersPerWindow) {
            reasons += PreTradeRejectionReason.ORDER_FREQUENCY_LIMIT_EXCEEDED
        }

        if (proposal.side == ProposedOrderSide.BUY &&
            proposal.orderValueBaseCurrency >= zero && proposal.estimatedCostsBaseCurrency >= zero &&
            state.availableCashBaseCurrency >= zero &&
            state.availableCashBaseCurrency < proposal.orderValueBaseCurrency.add(proposal.estimatedCostsBaseCurrency)
        ) {
            reasons += PreTradeRejectionReason.INSUFFICIENT_CASH
        }
        if (proposal.side == ProposedOrderSide.SELL &&
            proposal.quantity > zero && state.availableInstrumentQuantity >= zero &&
            state.availableInstrumentQuantity < proposal.quantity
        ) {
            reasons += PreTradeRejectionReason.INSUFFICIENT_POSITION
        }

        return PreTradeDecision(
            proposalId = proposal.proposalId,
            status = if (reasons.isEmpty()) PreTradeDecisionStatus.APPROVED else PreTradeDecisionStatus.REJECTED,
            reasons = reasons.toList(),
            riskSnapshot = snapshot,
            evaluatedAtEpochMillis = now
        )
    }

    private fun isTimestampValid(timestamp: Long, now: Long): Boolean =
        timestamp >= 0L && timestamp <= now

    private fun exceedsDeviation(actual: BigDecimal, reference: BigDecimal, maximumBps: BigDecimal): Boolean {
        val deviationBps = actual.subtract(reference).abs()
            .multiply(tenThousand, mathContext)
            .divide(reference, mathContext)
        return deviationBps > maximumBps
    }

    private fun minOfDecimal(first: BigDecimal, second: BigDecimal): BigDecimal =
        if (first <= second) first else second
}
