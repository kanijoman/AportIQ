package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** The proposal as it will be evaluated (#292): priced in its listing currency, with the FX to base currency. */
data class PreTradeOrderInput(
    val proposalId: String,
    val instrumentId: String,
    val listingId: String,
    val side: ProposedOrderSide,
    val quantity: BigDecimal,
    /** The limit price, or the executable side of the quote (ask to buy, bid to sell) for a market order. */
    val price: BigDecimal,
    val currency: String,
    /** Units of base currency per unit of [currency]; 1 when they are the same. */
    val fxRateToBaseCurrency: BigDecimal
)

/** Bid/ask of the exact listing, from the paper quote provider. */
data class PreTradeQuote(
    val bid: BigDecimal,
    val ask: BigDecimal,
    val observedAtEpochMillis: Long,
    val sourceId: String
)

/** What the paper account holds, from its own ledger: cash in the order currency and units of the instrument. */
data class PreTradeAccountHoldings(
    val cashInOrderCurrency: BigDecimal,
    val instrumentQuantity: BigDecimal
)

data class PreTradeStateInputs(
    val portfolioId: String,
    val order: PreTradeOrderInput,
    /** Fees and slippage of the paper execution, used as the cost estimate. */
    val costs: PaperExecutionPolicy,
    /** Point-in-time valuation at the evaluation instant. */
    val valuation: PortfolioPerformanceSnapshot,
    val holdings: PreTradeAccountHoldings,
    /** Verified asset class of each held instrument and of the proposed one; a missing one leaves the breakdown out. */
    val assetClasses: Map<String, AssetClass>,
    /** Daily valuation snapshots of the portfolio: the daily-loss reference and the drawdown history. */
    val history: List<PortfolioValuationSnapshot>,
    val quote: PreTradeQuote,
    val averageDailyTradedValue: TradedValue?,
    val duplicateOpenOrderExists: Boolean?,
    val ordersInWindow: Int,
    val killSwitchActive: Boolean,
    val marketOpen: Boolean,
    val evaluatedAtEpochMillis: Long,
    /** Assumed adverse move of a buy, as a fraction of its value (DECISIONS, #292). */
    val adverseMovePct: BigDecimal = AportIqRiskPolicy.manualOrderAdverseMovePct
)

data class PreTradeInputs(
    val proposal: ProposedOrder,
    val state: PreTradePortfolioState,
    val marketQuality: MarketQualitySnapshot
)

/** An input the evaluation needs cannot be established; the caller records a rejection with [reason]. */
class PreTradeInputsUnavailable(
    val reason: PreTradeRejectionReason,
    message: String,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

/**
 * Builds the evaluator inputs from real data (#292). It never fills a gap with a default: missing history throws
 * [PreTradeInputsUnavailable], and missing market-quality or classification data is passed as null so the evaluator
 * rejects. Costs and estimated loss round up, available cash rounds down: errors fall on the conservative side.
 */
object PreTradeStateBuilder {
    private const val MONEY_SCALE = 2
    private val basisPoints = BigDecimal("10000")
    private val two = BigDecimal("2")
    private val context = MathContext.DECIMAL128

    fun build(inputs: PreTradeStateInputs): PreTradeInputs {
        val proposal = proposedOrder(inputs)
        val delta = if (proposal.side == ProposedOrderSide.BUY) {
            proposal.orderValueBaseCurrency
        } else {
            valuedUnitsSold(inputs).negate()
        }
        val losses = PreTradeLossHistory.measure(inputs.history, inputs.valuation, inputs.evaluatedAtEpochMillis)
        val mid = inputs.quote.bid.add(inputs.quote.ask).divide(two, context)
        val state = PreTradePortfolioState(
            portfolioId = inputs.portfolioId,
            baseCurrency = inputs.valuation.baseCurrency,
            equityBaseCurrency = inputs.valuation.totalEquityBase,
            availableCashBaseCurrency = inputs.holdings.cashInOrderCurrency
                .multiply(inputs.order.fxRateToBaseCurrency).setScale(MONEY_SCALE, RoundingMode.DOWN),
            availableInstrumentQuantity = inputs.holdings.instrumentQuantity,
            projectedExposureByQuoteCurrencyBaseCurrency = PreTradeExposureProjection.byQuoteCurrency(inputs, delta),
            projectedExposureByAssetClassBaseCurrency = PreTradeExposureProjection.byAssetClass(inputs, delta),
            projectedInstrumentExposureBaseCurrency = PreTradeExposureProjection.instrument(inputs, delta),
            projectedPortfolioExposureBaseCurrency =
                inputs.valuation.marketValueBase.add(delta).max(BigDecimal.ZERO),
            dailyLossBaseCurrency = losses.dailyLossBase,
            drawdownFraction = losses.drawdownFraction,
            ordersInWindow = inputs.ordersInWindow,
            latestMarketPrice = mid,
            latestMarketPriceListingId = inputs.order.listingId,
            latestMarketPriceCurrency = inputs.order.currency,
            latestMarketPriceObservedAtEpochMillis = inputs.quote.observedAtEpochMillis,
            valuationAsOfEpochMillis = valuationAsOf(inputs.valuation),
            killSwitchActive = inputs.killSwitchActive,
            marketOpen = inputs.marketOpen
        )
        return PreTradeInputs(proposal, state, marketQuality(inputs, mid))
    }

    private fun proposedOrder(inputs: PreTradeStateInputs): ProposedOrder {
        val order = inputs.order
        val fx = order.fxRateToBaseCurrency
        val notional = order.quantity.multiply(order.price)
        val policy = inputs.costs
        // Like the paper broker, the fee is charged on the slipped notional; for a sell this over-estimates it.
        val slippage = notional.multiply(policy.slippageBps).divide(basisPoints, context)
        val costs = policy.fixedFee
            .add(notional.add(slippage).multiply(policy.proportionalFeeRate))
            .add(slippage)
            .multiply(fx).setScale(MONEY_SCALE, RoundingMode.UP)
        val value = notional.multiply(fx).setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        val loss = if (order.side == ProposedOrderSide.BUY) {
            value.multiply(inputs.adverseMovePct).setScale(MONEY_SCALE, RoundingMode.UP).add(costs)
        } else {
            costs
        }
        return ProposedOrder(
            proposalId = order.proposalId, instrumentId = order.instrumentId, listingId = order.listingId,
            side = order.side, quantity = order.quantity, limitPrice = order.price, currency = order.currency,
            fxRateToBaseCurrency = fx, orderValueBaseCurrency = value, estimatedCostsBaseCurrency = costs,
            estimatedLossBaseCurrency = loss
        )
    }

    /**
     * Exposure a sell removes: its units at the price the valuation used for them, so the projection stays on the
     * valuation's basis. Units the valuation does not hold remove nothing (the quantity check rejects the sale).
     */
    private fun valuedUnitsSold(inputs: PreTradeStateInputs): BigDecimal {
        val order = inputs.order
        val price = inputs.valuation.marketDataUsed.firstOrNull {
            it.instrumentId == order.instrumentId && it.listingId == order.listingId && it.currency == order.currency
        } ?: return BigDecimal.ZERO
        return order.quantity.multiply(price.price).multiply(order.fxRateToBaseCurrency)
            .setScale(MONEY_SCALE, RoundingMode.HALF_UP)
    }

    /**
     * The oldest price or valuation FX the valuation used; the valuation instant when it used none. The FX that
     * converted past transactions at their own dates is history, not valuation data, and does not age it.
     */
    private fun valuationAsOf(valuation: PortfolioPerformanceSnapshot): Long {
        val prices = valuation.marketDataUsed.map { it.observedAtEpochMillis }
        val rates = valuation.valuationFxDataUsed.map { it.observedAtEpochMillis }
        return (prices + rates).minOrNull() ?: valuation.valuationAtEpochMillis
    }

    private fun marketQuality(inputs: PreTradeStateInputs, mid: BigDecimal): MarketQualitySnapshot {
        val quote = inputs.quote
        val spread = if (quote.bid.signum() > 0 && quote.ask >= quote.bid) {
            quote.ask.subtract(quote.bid).multiply(basisPoints).divide(mid, context)
                .setScale(MONEY_SCALE, RoundingMode.UP)
        } else {
            null
        }
        val traded = inputs.averageDailyTradedValue
        val tradedAt = traded?.latestSessionObservedAtEpochMillis ?: Long.MAX_VALUE
        val observedAt = minOf(quote.observedAtEpochMillis, tradedAt)
        return MarketQualitySnapshot(
            sourceId = quote.sourceId,
            observedAtEpochMillis = observedAt,
            spreadBps = spread,
            averageDailyTradedValueBaseCurrency = traded?.valueBaseCurrency,
            duplicateOpenOrderExists = inputs.duplicateOpenOrderExists
        )
    }
}

/** Exposure after the proposal; a sell never projects a negative exposure. */
internal object PreTradeExposureProjection {
    fun instrument(inputs: PreTradeStateInputs, delta: BigDecimal): BigDecimal =
        inputs.valuation.positionExposuresBase.filter { it.instrumentId == inputs.order.instrumentId }
            .fold(BigDecimal.ZERO) { sum, position -> sum.add(position.marketValueBase) }
            .add(delta).max(BigDecimal.ZERO)

    fun byQuoteCurrency(inputs: PreTradeStateInputs, delta: BigDecimal): Map<String, BigDecimal> {
        val totals = inputs.valuation.positionExposuresBase.groupBy { it.quoteCurrency }
            .mapValues { (_, positions) -> positions.fold(BigDecimal.ZERO) { sum, p -> sum.add(p.marketValueBase) } }
            .toMutableMap()
        val current = totals[inputs.order.currency] ?: BigDecimal.ZERO
        totals[inputs.order.currency] = current.add(delta).max(BigDecimal.ZERO)
        return totals
    }

    /** Every class, or null when any held or proposed instrument lacks a verified class. */
    fun byAssetClass(inputs: PreTradeStateInputs, delta: BigDecimal): Map<AssetClass, BigDecimal>? {
        val classes = inputs.assetClasses
        val proposedClass = classes[inputs.order.instrumentId]
        if (proposedClass == null || inputs.valuation.positionExposuresBase.any { it.instrumentId !in classes }) {
            return null
        }
        val totals = AssetClass.entries.associateWith { BigDecimal.ZERO }.toMutableMap()
        inputs.valuation.positionExposuresBase.forEach { position ->
            val assetClass = classes.getValue(position.instrumentId)
            totals[assetClass] = totals.getValue(assetClass).add(position.marketValueBase)
        }
        totals[proposedClass] = totals.getValue(proposedClass).add(delta).max(BigDecimal.ZERO)
        return totals
    }
}

internal data class PreTradeLosses(val dailyLossBase: BigDecimal, val drawdownFraction: BigDecimal)

/**
 * Loss measures from the daily snapshots plus the current valuation. External flows are removed: a deposit is not a
 * gain and a withdrawal is not a loss. The daily reference is the last snapshot before the evaluation's UTC day.
 */
internal object PreTradeLossHistory {
    private const val DAY_MILLIS = 86_400_000L
    private val context = MathContext.DECIMAL128

    fun measure(
        history: List<PortfolioValuationSnapshot>,
        current: PortfolioPerformanceSnapshot,
        evaluatedAtEpochMillis: Long
    ): PreTradeLosses {
        val known = history.filter { it.valuationAtEpochMillis <= evaluatedAtEpochMillis }
            .sortedBy { it.valuationAtEpochMillis }
        if (known.any { it.baseCurrency != current.baseCurrency || it.totalEquityBase.signum() <= 0 }) {
            throw PreTradeInputsUnavailable(
                PreTradeRejectionReason.INVALID_PORTFOLIO_STATE, "Snapshot history is not comparable"
            )
        }
        val dayStart = evaluatedAtEpochMillis - Math.floorMod(evaluatedAtEpochMillis, DAY_MILLIS)
        val reference = known.lastOrNull { it.valuationAtEpochMillis < dayStart }
            ?: throw PreTradeInputsUnavailable(
                PreTradeRejectionReason.RISK_HISTORY_MISSING, "No valuation snapshot before the current UTC day"
            )
        val flowsToday = current.externalFlowsBase.subtract(reference.externalFlowsBase)
        val dailyLoss = reference.totalEquityBase.add(flowsToday).subtract(current.totalEquityBase).max(BigDecimal.ZERO)
        return PreTradeLosses(dailyLoss, drawdown(known, current))
    }

    /** Current drawdown of the flow-adjusted equity index from its peak, in [0, 1]. */
    private fun drawdown(known: List<PortfolioValuationSnapshot>, current: PortfolioPerformanceSnapshot): BigDecimal {
        val points = known.map { it.totalEquityBase to it.externalFlowsBase } +
            (current.totalEquityBase to current.externalFlowsBase)
        var index = BigDecimal.ONE
        var peak = BigDecimal.ONE
        points.zipWithNext { (previousEquity, previousFlows), (equity, flows) ->
            val growth = equity.subtract(flows.subtract(previousFlows)).divide(previousEquity, context)
            index = index.multiply(growth, context).max(BigDecimal.ZERO)
            peak = peak.max(index)
        }
        return BigDecimal.ONE.subtract(index.divide(peak, context)).max(BigDecimal.ZERO).min(BigDecimal.ONE)
    }
}
