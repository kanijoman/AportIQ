package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext

private typealias Reason = PreTradeRejectionReason
internal typealias PreTradeRule = (PreTradeCheck) -> Unit

private val zero = BigDecimal.ZERO
private val one = BigDecimal.ONE
private val currencyPattern = Regex("[A-Z]{3}")

/** Largest difference tolerated between a declared base-currency order value and quantity × price × FX. */
private val orderValueTolerance = BigDecimal("0.01")

private inline fun passes(validation: () -> Unit): Boolean = try {
    validation()
    true
} catch (_: IllegalArgumentException) {
    false
}

/** One pre-trade evaluation in progress: its inputs, the limits derived from them and the reasons found, in order. */
internal class PreTradeCheck(request: PreTradeEvaluationRequest) {
    val origin = request.origin
    val signal = request.signal
    val snapshot = request.riskSnapshot
    val profile = snapshot.profile
    val proposal = request.proposal
    val state = request.portfolioState
    val now = request.evaluatedAtEpochMillis
    val marketQuality = request.marketQuality
    val classification = request.instrumentClassification

    /** The stricter of the profile and the global guardrails. */
    val maxAgeMillis = minOf(profile.maxDataAgeMillis, snapshot.guardrails.maxDataAgeMillis)
    val maxDeviationBps: BigDecimal = minOf(profile.maxPriceDeviationBps, snapshot.guardrails.maxPriceDeviationBps)

    val reasons = linkedSetOf<PreTradeRejectionReason>()

    fun reject(reason: PreTradeRejectionReason) {
        reasons += reason
    }

    fun rejectIf(condition: Boolean, reason: PreTradeRejectionReason) {
        if (condition) reasons += reason
    }

    /** A timestamp that is not negative and not in the future of the evaluation. */
    fun isKnown(timestamp: Long) = timestamp in 0L..now

    fun isStale(timestamp: Long) = isKnown(timestamp) && now - timestamp > maxAgeMillis
}

/**
 * The pre-trade guards, one object per concern. They only add reasons: every applicable reason is reported
 * (nothing short-circuits a later guard), and [all] fixes the order in which they appear in a decision.
 */
internal object PreTradeRiskRules {
    val all: List<PreTradeRule> = SignalGuards.rules + InputGuards.rules + MarketQualityGuards.rules +
        PriceGuards.rules + ExposureGuards.rules + LimitGuards.rules
}

/** The proposal comes from a valid, current signal of the same scope and side. */
private object SignalGuards {
    val rules: List<PreTradeRule> = listOf(
        this::evaluationTime, this::originAgreement, this::signalAndProfileValidity, this::signalScope
    )

    private fun evaluationTime(c: PreTradeCheck) {
        val snapshotAt = c.snapshot.evaluatedAtEpochMillis
        c.rejectIf(c.now < 0L || snapshotAt < 0L || c.now < snapshotAt, Reason.INVALID_EVALUATION_TIME)
    }

    /** A STRATEGY proposal brings its signal; a MANUAL one brings none and is judged under the portfolio profile. */
    private fun originAgreement(c: PreTradeCheck) {
        val consistent = when (c.origin) {
            ProposalOrigin.STRATEGY -> c.signal != null
            ProposalOrigin.MANUAL -> c.signal == null && c.profile.strategyId == null
        }
        c.rejectIf(!consistent, Reason.SIGNAL_ORIGIN_MISMATCH)
    }

    private fun signalAndProfileValidity(c: PreTradeCheck) {
        val signal = c.signal
        if (signal != null) {
            c.rejectIf(!passes { StrategySignalValidator.validate(signal) }, Reason.INVALID_SIGNAL)
        }
        c.rejectIf(
            !passes { RiskProfileValidator.validate(c.profile, c.snapshot.guardrails) },
            Reason.INVALID_RISK_PROFILE
        )
        c.rejectIf(signal != null && signal.generatedAtEpochMillis > c.now, Reason.INVALID_SIGNAL)
    }

    private fun signalScope(c: PreTradeCheck) {
        val signal = c.signal ?: return
        c.rejectIf(c.now >= signal.validUntilEpochMillis, Reason.SIGNAL_EXPIRED)
        val otherStrategy = c.profile.strategyId != null && signal.strategyId != c.profile.strategyId
        val otherScope = signal.portfolioId != c.profile.portfolioId || signal.instrumentId != c.proposal.instrumentId
        c.rejectIf(otherStrategy || otherScope, Reason.SIGNAL_SCOPE_MISMATCH)
        c.rejectIf(signal.action == SignalAction.HOLD, Reason.UNSUPPORTED_SIGNAL_ACTION)
        val expectedSide = when (signal.action) {
            SignalAction.BUY -> ProposedOrderSide.BUY
            SignalAction.SELL -> ProposedOrderSide.SELL
            SignalAction.HOLD -> null
        }
        c.rejectIf(expectedSide != null && c.proposal.side != expectedSide, Reason.SIGNAL_SIDE_MISMATCH)
    }
}

/** The proposal, the portfolio state and the market data are well formed and agree on scope and currency. */
private object InputGuards {
    val rules: List<PreTradeRule> = listOf(
        this::proposalShape, this::orderValueReconciliation, this::portfolioStateShape, this::marketDataShape,
        this::scopeAndCurrency, this::tradingStatus
    )

    private fun proposalShape(c: PreTradeCheck) = c.rejectIf(!c.proposal.isWellFormed(), Reason.INVALID_PROPOSAL)

    /** Only for a well-formed proposal: a malformed one is already rejected and has nothing to reconcile. */
    private fun orderValueReconciliation(c: PreTradeCheck) {
        val proposal = c.proposal
        if (!proposal.isWellFormed()) return
        val computed = proposal.quantity.multiply(proposal.limitPrice).multiply(proposal.fxRateToBaseCurrency)
        val sameCurrencyWithFx = proposal.currency == c.state.baseCurrency &&
            proposal.fxRateToBaseCurrency.compareTo(one) != 0
        c.rejectIf(
            proposal.orderValueBaseCurrency.subtract(computed).abs() > orderValueTolerance || sameCurrencyWithFx,
            Reason.ORDER_VALUE_MISMATCH
        )
    }

    private fun portfolioStateShape(c: PreTradeCheck) =
        c.rejectIf(!c.state.isWellFormed(), Reason.INVALID_PORTFOLIO_STATE)

    private fun marketDataShape(c: PreTradeCheck) {
        val state = c.state
        c.rejectIf(
            state.latestMarketPrice <= zero || !c.isKnown(state.latestMarketPriceObservedAtEpochMillis),
            Reason.INVALID_MARKET_DATA
        )
        c.rejectIf(
            state.latestMarketPriceListingId != c.proposal.listingId ||
                state.latestMarketPriceCurrency != c.proposal.currency,
            Reason.MARKET_DATA_SCOPE_MISMATCH
        )
        c.rejectIf(!c.isKnown(state.valuationAsOfEpochMillis), Reason.INVALID_PORTFOLIO_VALUATION)
    }

    private fun scopeAndCurrency(c: PreTradeCheck) {
        val state = c.state
        c.rejectIf(
            state.portfolioId.isNotBlank() && state.portfolioId != c.profile.portfolioId,
            Reason.PORTFOLIO_SCOPE_MISMATCH
        )
        val signalCurrency = c.signal?.currency
        c.rejectIf(
            c.profile.baseCurrency != state.baseCurrency ||
                (signalCurrency != null && c.proposal.currency != signalCurrency),
            Reason.CURRENCY_MISMATCH
        )
    }

    private fun tradingStatus(c: PreTradeCheck) {
        c.rejectIf(c.state.killSwitchActive, Reason.KILL_SWITCH_ACTIVE)
        c.rejectIf(!c.state.marketOpen, Reason.MARKET_CLOSED)
    }

    private fun ProposedOrder.isWellFormed() =
        proposalId.isNotBlank() && instrumentId.isNotBlank() && listingId.isNotBlank() &&
            fxRateToBaseCurrency > zero && quantity > zero && limitPrice > zero && currencyPattern.matches(currency) &&
            orderValueBaseCurrency > zero && estimatedCostsBaseCurrency >= zero && estimatedLossBaseCurrency > zero

    private fun PreTradePortfolioState.isWellFormed() =
        portfolioId.isNotBlank() && currencyPattern.matches(baseCurrency) &&
            equityBaseCurrency > zero && availableCashBaseCurrency >= zero && availableInstrumentQuantity >= zero &&
            projectedInstrumentExposureBaseCurrency >= zero && projectedPortfolioExposureBaseCurrency >= zero &&
            dailyLossBaseCurrency >= zero && drawdownFraction >= zero && drawdownFraction <= one && ordersInWindow >= 0
}

/** Spread, liquidity, duplicate orders and the provenance of those measurements. */
private object MarketQualityGuards {
    val rules: List<PreTradeRule> = listOf(this::marketQualityPolicy, this::marketQuality)

    private fun marketQualityPolicy(c: PreTradeCheck) {
        val policy = c.snapshot.marketQualityGuardrails
        if (policy == null) {
            c.reject(Reason.MARKET_QUALITY_POLICY_MISSING)
        } else {
            c.rejectIf(!policy.isWellFormed(), Reason.INVALID_MARKET_QUALITY_POLICY)
        }
    }

    private fun marketQuality(c: PreTradeCheck) {
        val quality = c.marketQuality
        if (quality == null) {
            c.reject(Reason.MARKET_LIQUIDITY_DATA_MISSING)
            c.reject(Reason.DUPLICATE_ORDER_STATUS_UNKNOWN)
            return
        }
        marketQualityProvenance(c, quality)
        marketQualityLiquidity(c, quality)
    }

    private fun marketQualityProvenance(c: PreTradeCheck, quality: MarketQualitySnapshot) {
        if (quality.sourceId.isBlank() || !c.isKnown(quality.observedAtEpochMillis)) {
            c.reject(Reason.INVALID_MARKET_QUALITY_DATA)
        } else {
            val maxAge = maxOf(0L, c.maxAgeMillis)
            c.rejectIf(c.now - quality.observedAtEpochMillis > maxAge, Reason.STALE_MARKET_QUALITY_DATA)
        }
        val expectedSource = c.snapshot.marketQualityGuardrails?.expectedMarketDataSourceId.orEmpty()
        c.rejectIf(
            expectedSource.isNotBlank() && quality.sourceId != expectedSource,
            Reason.MARKET_QUALITY_SOURCE_MISMATCH
        )
    }

    private fun marketQualityLiquidity(c: PreTradeCheck, quality: MarketQualitySnapshot) {
        val spread = quality.spreadBps
        val tradedValue = quality.averageDailyTradedValueBaseCurrency
        val negative = (spread != null && spread < zero) || (tradedValue != null && tradedValue < zero)
        c.rejectIf(spread == null || tradedValue == null || negative, Reason.MARKET_LIQUIDITY_DATA_MISSING)
        c.rejectIf(negative, Reason.INVALID_MARKET_QUALITY_DATA)
        when (quality.duplicateOpenOrderExists) {
            null -> c.reject(Reason.DUPLICATE_ORDER_STATUS_UNKNOWN)
            true -> c.reject(Reason.DUPLICATE_ORDER)
            false -> Unit
        }
        val policy = c.snapshot.marketQualityGuardrails ?: return
        c.rejectIf(spread != null && spread >= zero && spread > policy.maxSpreadBps, Reason.SPREAD_LIMIT_EXCEEDED)
        c.rejectIf(
            tradedValue != null && tradedValue >= zero &&
                tradedValue < policy.minimumAverageDailyTradedValueBaseCurrency,
            Reason.INSUFFICIENT_MARKET_LIQUIDITY
        )
    }

    private fun MarketQualityGuardrails.isWellFormed() =
        policyId.isNotBlank() && version > 0 && sourceId.isNotBlank() && expectedMarketDataSourceId.isNotBlank() &&
            maxSpreadBps >= zero && minimumAverageDailyTradedValueBaseCurrency > zero
}

/** Fresh prices and valuation, and prices within the allowed deviation. */
private object PriceGuards {
    private val tenThousand = BigDecimal("10000")
    private val mathContext = MathContext.DECIMAL128

    val rules: List<PreTradeRule> = listOf(this::freshness, this::priceDeviation)

    private fun freshness(c: PreTradeCheck) {
        c.rejectIf(c.isStale(c.state.latestMarketPriceObservedAtEpochMillis), Reason.STALE_MARKET_DATA)
        c.signal?.let { c.rejectIf(c.isStale(it.priceObservedAtEpochMillis), Reason.STALE_MARKET_DATA) }
        c.rejectIf(c.isStale(c.state.valuationAsOfEpochMillis), Reason.STALE_PORTFOLIO_VALUATION)
        c.rejectIf(c.isStale(c.snapshot.evaluatedAtEpochMillis), Reason.STALE_RISK_SNAPSHOT)
    }

    private fun priceDeviation(c: PreTradeCheck) {
        val latest = c.state.latestMarketPrice
        val reference = c.signal?.referencePrice ?: zero
        val limit = c.proposal.limitPrice
        c.rejectIf(
            latest > zero && reference > zero && exceedsDeviation(latest, reference, c.maxDeviationBps),
            Reason.PRICE_DEVIATION_EXCEEDED
        )
        c.rejectIf(
            latest > zero && limit > zero && exceedsDeviation(limit, latest, c.maxDeviationBps),
            Reason.PRICE_DEVIATION_EXCEEDED
        )
    }

    private fun exceedsDeviation(actual: BigDecimal, reference: BigDecimal, maximumBps: BigDecimal): Boolean {
        val deviationBps = actual.subtract(reference).abs()
            .multiply(tenThousand, mathContext)
            .divide(reference, mathContext)
        return deviationBps > maximumBps
    }
}

/** Projected exposure by quote currency and by verified asset class. */
private object ExposureGuards {
    val rules: List<PreTradeRule> = listOf(
        this::quoteCurrencyExposure, this::assetClassPolicy, this::instrumentClassification, this::assetClassExposure
    )

    private fun quoteCurrencyExposure(c: PreTradeCheck) {
        val policy = c.snapshot.exposureGuardrails
        val limitPct = policy?.maxQuoteCurrencyExposurePct?.takeIf { it > zero && it <= one }
        if (policy == null) {
            c.reject(Reason.CURRENCY_EXPOSURE_POLICY_MISSING)
        } else {
            c.rejectIf(limitPct == null, Reason.INVALID_CURRENCY_EXPOSURE_DATA)
        }
        val exposures = c.state.projectedExposureByQuoteCurrencyBaseCurrency
        if (exposures == null) {
            c.reject(Reason.CURRENCY_EXPOSURE_DATA_MISSING)
            return
        }
        c.rejectIf(
            exposures.any { (currency, value) -> !currencyPattern.matches(currency) || value < zero },
            Reason.INVALID_CURRENCY_EXPOSURE_DATA
        )
        val projected = exposures[c.proposal.currency]
        if (projected == null) {
            c.reject(Reason.CURRENCY_EXPOSURE_DATA_MISSING)
            return
        }
        val equity = c.state.equityBaseCurrency
        c.rejectIf(
            limitPct != null && projected >= zero && equity > zero && projected > equity.multiply(limitPct),
            Reason.CURRENCY_EXPOSURE_LIMIT_EXCEEDED
        )
    }

    private fun assetClassPolicy(c: PreTradeCheck) {
        val policy = c.snapshot.assetClassExposureGuardrails
        if (policy == null) {
            c.reject(Reason.ASSET_CLASS_EXPOSURE_POLICY_MISSING)
        } else {
            c.rejectIf(!policy.isWellFormed(), Reason.INVALID_ASSET_CLASS_EXPOSURE_DATA)
        }
    }

    private fun instrumentClassification(c: PreTradeCheck) {
        val classification = c.classification
        val policyTaxonomy = c.snapshot.assetClassExposureGuardrails?.taxonomyVersion
        when {
            classification == null -> c.reject(Reason.ASSET_CLASS_CLASSIFICATION_MISSING)
            !isTrustworthy(c, classification) || policyTaxonomy.differsFrom(classification.taxonomyVersion) ->
                c.reject(Reason.INVALID_ASSET_CLASS_CLASSIFICATION)
            classification.instrumentId != c.proposal.instrumentId ->
                c.reject(Reason.INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH)
        }
    }

    private fun assetClassExposure(c: PreTradeCheck) {
        val exposures = c.state.projectedExposureByAssetClassBaseCurrency
        val limitPct = c.snapshot.assetClassExposureGuardrails?.maxExposurePct?.takeIf { it > zero && it <= one }
        val equity = c.state.equityBaseCurrency
        when {
            // A complete breakdown is required: omitted classes must not hide existing concentration.
            exposures == null || exposures.keys != AssetClass.values().toSet() ->
                c.reject(Reason.ASSET_CLASS_EXPOSURE_DATA_MISSING)
            exposures.values.any { it < zero } -> c.reject(Reason.INVALID_ASSET_CLASS_EXPOSURE_DATA)
            // A proposal in one class must not proceed while any class is already over its hard cap.
            limitPct != null && equity > zero && exposures.values.any { it > equity.multiply(limitPct) } ->
                c.reject(Reason.ASSET_CLASS_EXPOSURE_LIMIT_EXCEEDED)
        }
    }

    private fun String?.differsFrom(taxonomyVersion: String) = this != null && this != taxonomyVersion

    /**
     * A classification counts while it is valid (verified, known and effective at the evaluation), not while it is
     * younger than the market-data age: a classification is reference data, not a quote.
     */
    private fun isTrustworthy(c: PreTradeCheck, classification: VerifiedAssetClassification) =
        passes { VerifiedAssetClassificationValidator.validate(classification) } &&
            classification.isKnownAt(c.now) && classification.isEffectiveAt(c.now)

    private fun AssetClassExposureGuardrails.isWellFormed() =
        maxExposurePct > zero && maxExposurePct <= one && taxonomyVersion == ASSET_CLASS_TAXONOMY_VERSION
}

/** Profile limits on trade risk, exposure, daily loss, drawdown and order rate; cash and position. */
private object LimitGuards {
    val rules: List<PreTradeRule> = listOf(this::equityLimits, this::drawdownAndFrequency, this::cashAndPosition)

    private fun equityLimits(c: PreTradeCheck) {
        val equity = c.state.equityBaseCurrency
        if (equity <= zero) return
        val proposal = c.proposal
        val state = c.state
        val profile = c.profile
        val loss = proposal.estimatedLossBaseCurrency
        val orderValue = proposal.orderValueBaseCurrency
        val instrument = state.projectedInstrumentExposureBaseCurrency
        val portfolio = state.projectedPortfolioExposureBaseCurrency
        val dailyLoss = state.dailyLossBaseCurrency
        c.rejectIf(loss >= zero && loss > equity.multiply(profile.maxRiskPerTradePct), Reason.TRADE_RISK_LIMIT_EXCEEDED)
        c.rejectIf(
            orderValue > zero && orderValue > equity.multiply(profile.maxOrderExposurePct),
            Reason.ORDER_EXPOSURE_LIMIT_EXCEEDED
        )
        c.rejectIf(
            instrument >= zero && instrument > equity.multiply(profile.maxInstrumentExposurePct),
            Reason.INSTRUMENT_EXPOSURE_LIMIT_EXCEEDED
        )
        c.rejectIf(
            portfolio >= zero && portfolio > equity.multiply(profile.maxPortfolioExposurePct),
            Reason.PORTFOLIO_EXPOSURE_LIMIT_EXCEEDED
        )
        c.rejectIf(
            dailyLoss >= zero && loss >= zero && dailyLoss.add(loss) > equity.multiply(profile.maxDailyLossPct),
            Reason.DAILY_LOSS_LIMIT_EXCEEDED
        )
    }

    private fun drawdownAndFrequency(c: PreTradeCheck) {
        val drawdown = c.state.drawdownFraction
        c.rejectIf(drawdown >= zero && drawdown > c.profile.maxDrawdownPct, Reason.DRAWDOWN_LIMIT_EXCEEDED)
        c.rejectIf(c.state.ordersInWindow >= c.profile.maxOrdersPerWindow, Reason.ORDER_FREQUENCY_LIMIT_EXCEEDED)
    }

    private fun cashAndPosition(c: PreTradeCheck) {
        val proposal = c.proposal
        val cash = c.state.availableCashBaseCurrency
        val held = c.state.availableInstrumentQuantity
        val orderValue = proposal.orderValueBaseCurrency
        val costs = proposal.estimatedCostsBaseCurrency
        c.rejectIf(
            proposal.side == ProposedOrderSide.BUY && orderValue >= zero && costs >= zero &&
                cash >= zero && cash < orderValue.add(costs),
            Reason.INSUFFICIENT_CASH
        )
        c.rejectIf(
            proposal.side == ProposedOrderSide.SELL && proposal.quantity > zero &&
                held >= zero && held < proposal.quantity,
            Reason.INSUFFICIENT_POSITION
        )
    }
}
