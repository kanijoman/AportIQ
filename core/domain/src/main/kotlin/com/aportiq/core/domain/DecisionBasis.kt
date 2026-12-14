package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext

/**
 * What a pre-trade decision was judged against (#246): the paper quote it used, the profile's price guard and the
 * execution costs it assumed. The approval lapses when the market moves past the guard or the costs change.
 */
data class DecisionBasis(
    val bidPrice: BigDecimal,
    val askPrice: BigDecimal,
    val quoteObservedAtEpochMillis: Long,
    val quoteSourceId: String,
    /** The profile's maximum price deviation, in basis points, in force when the decision was taken. */
    val maxPriceDeviationBps: BigDecimal,
    val costs: PaperExecutionPolicy
) {
    init {
        require(bidPrice.signum() > 0 && askPrice >= bidPrice) { "A quote needs a positive bid not above the ask" }
        require(quoteSourceId.isNotBlank()) { "The quote source is required" }
        require(maxPriceDeviationBps.signum() >= 0) { "The price guard cannot be negative" }
    }

    val midPrice: BigDecimal get() = bidPrice.add(askPrice).divide(TWO, MathContext.DECIMAL128)

    private companion object {
        val TWO = BigDecimal("2")
    }
}

/** The market as it stands when an approved order is about to be sent: its book and the costs in force. */
data class ApprovalMarket(
    val bidPrice: BigDecimal,
    val askPrice: BigDecimal,
    val costs: PaperExecutionPolicy
) {
    init {
        require(bidPrice.signum() > 0 && askPrice >= bidPrice) { "A quote needs a positive bid not above the ask" }
    }

    val midPrice: BigDecimal get() = bidPrice.add(askPrice).divide(BigDecimal("2"), MathContext.DECIMAL128)
}

/** Why an approved decision no longer covers the market an order would meet. */
enum class MarketDenial { NO_BASIS, NO_CURRENT_MARKET, PRICE_MOVED, COSTS_CHANGED }
