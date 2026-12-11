package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * Expected cost of a paper order, in its quote currency. The single definition shared by the pre-trade gate and the
 * proposal screen (#300): like the paper broker, the fee is charged on the slipped notional (for a sell this
 * over-estimates it) and the slippage itself is a cost.
 */
object PaperOrderCosts {
    private val basisPoints = BigDecimal("10000")

    data class Estimate(val notional: BigDecimal, val costs: BigDecimal)

    fun estimate(quantity: BigDecimal, price: BigDecimal, policy: PaperExecutionPolicy): Estimate {
        val notional = quantity.multiply(price)
        val slippage = notional.multiply(policy.slippageBps).divide(basisPoints, MathContext.DECIMAL128)
        val costs = policy.fixedFee
            .add(notional.add(slippage).multiply(policy.proportionalFeeRate))
            .add(slippage)
        return Estimate(notional, costs)
    }
}

/** What a proposal is expected to cost, in the quote currency and, when an FX rate is known, in the base currency. */
data class PaperOrderEstimate(
    val priceBasis: PriceBasis,
    val referencePrice: BigDecimal,
    val currency: String,
    val notional: BigDecimal,
    val costs: BigDecimal,
    val baseCurrency: String,
    val fxRateToBase: BigDecimal?,
    val notionalBase: BigDecimal?,
    val costsBase: BigDecimal?
) {
    /** Where the reference price comes from: the order's limit, or the side of the book it would execute against. */
    enum class PriceBasis { LIMIT, ASK, BID }
}

object PaperOrderEstimator {
    private const val MONEY_SCALE = 2

    /**
     * Null when a market order has no [quote] to price it. Base-currency amounts are null without [fxRateToBase];
     * they round like the gate does: value half-up, costs up (the conservative side).
     */
    fun estimate(
        request: BrokerOrderRequest,
        quote: PaperMarketQuote?,
        policy: PaperExecutionPolicy,
        baseCurrency: String,
        fxRateToBase: BigDecimal?
    ): PaperOrderEstimate? {
        val basis = when {
            request.orderType == BrokerOrderType.LIMIT -> PaperOrderEstimate.PriceBasis.LIMIT
            request.side == BrokerOrderSide.BUY -> PaperOrderEstimate.PriceBasis.ASK
            else -> PaperOrderEstimate.PriceBasis.BID
        }
        val price = when (basis) {
            PaperOrderEstimate.PriceBasis.LIMIT -> requireNotNull(request.limitPrice)
            PaperOrderEstimate.PriceBasis.ASK -> quote?.askPrice
            PaperOrderEstimate.PriceBasis.BID -> quote?.bidPrice
        } ?: return null
        val cost = PaperOrderCosts.estimate(request.quantity, price, policy)
        return PaperOrderEstimate(
            priceBasis = basis, referencePrice = price, currency = request.currency,
            notional = CurrencyScale.round(cost.notional, request.currency),
            costs = cost.costs.setScale(MONEY_SCALE, RoundingMode.UP),
            baseCurrency = baseCurrency, fxRateToBase = fxRateToBase,
            notionalBase = fxRateToBase?.let { cost.notional.multiply(it).setScale(MONEY_SCALE, RoundingMode.HALF_UP) },
            costsBase = fxRateToBase?.let { cost.costs.multiply(it).setScale(MONEY_SCALE, RoundingMode.UP) }
        )
    }
}
