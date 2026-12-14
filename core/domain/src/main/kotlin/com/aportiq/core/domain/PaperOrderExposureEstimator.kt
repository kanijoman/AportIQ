package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Base-currency value held in one instrument (all its listings) according to [PortfolioPerformanceSnapshot]. */
internal fun PortfolioPerformanceSnapshot.instrumentExposureBase(instrumentId: String): BigDecimal =
    positionExposuresBase.filter { it.instrumentId == instrumentId }
        .fold(BigDecimal.ZERO) { sum, position -> sum.add(position.marketValueBase) }

/** How a proposal moves the instrument and invested exposure, in base currency and as a fraction of equity (#300). */
data class PaperOrderExposureImpact(
    val baseCurrency: String,
    val equityBase: BigDecimal,
    val instrumentBefore: BigDecimal,
    val instrumentAfter: BigDecimal,
    val portfolioBefore: BigDecimal,
    val portfolioAfter: BigDecimal
) {
    val instrumentFractionBefore: BigDecimal get() = fraction(instrumentBefore)
    val instrumentFractionAfter: BigDecimal get() = fraction(instrumentAfter)
    val portfolioFractionBefore: BigDecimal get() = fraction(portfolioBefore)
    val portfolioFractionAfter: BigDecimal get() = fraction(portfolioAfter)

    private fun fraction(value: BigDecimal) = value.divide(equityBase, MathContext.DECIMAL128)
        .setScale(FRACTION_SCALE, RoundingMode.HALF_UP)

    private companion object {
        const val FRACTION_SCALE = 4
    }
}

/**
 * Projects the exposure after a proposal exactly like the pre-trade gate does ([PreTradeStateBuilder]): a buy adds its
 * base value, a sale removes its units at the price the valuation used, and neither goes below zero. Informational;
 * the gate stays the authority. Null when the projection cannot be established (no base value, no equity, or a sale
 * of a listing the valuation has no price for), never a guess.
 */
object PaperOrderExposureEstimator {
    private const val MONEY_SCALE = 2

    fun estimate(
        request: BrokerOrderRequest,
        listingId: String,
        notionalBase: BigDecimal?,
        fxRateToBase: BigDecimal?,
        valuation: PortfolioPerformanceSnapshot
    ): PaperOrderExposureImpact? {
        val delta = when (request.side) {
            BrokerOrderSide.BUY -> notionalBase
            BrokerOrderSide.SELL -> valuedUnitsSold(request, listingId, fxRateToBase, valuation)?.negate()
        }
        if (delta == null || valuation.totalEquityBase.signum() <= 0) return null
        val instrumentBefore = valuation.instrumentExposureBase(request.instrumentId)
        return PaperOrderExposureImpact(
            baseCurrency = valuation.baseCurrency,
            equityBase = valuation.totalEquityBase,
            instrumentBefore = instrumentBefore,
            instrumentAfter = instrumentBefore.add(delta).max(BigDecimal.ZERO),
            portfolioBefore = valuation.marketValueBase,
            portfolioAfter = valuation.marketValueBase.add(delta).max(BigDecimal.ZERO)
        )
    }

    private fun valuedUnitsSold(
        request: BrokerOrderRequest,
        listingId: String,
        fxRateToBase: BigDecimal?,
        valuation: PortfolioPerformanceSnapshot
    ): BigDecimal? {
        val price = valuation.marketDataUsed.firstOrNull {
            it.instrumentId == request.instrumentId && it.listingId == listingId && it.currency == request.currency
        }
        return if (price == null || fxRateToBase == null) {
            null
        } else {
            request.quantity.multiply(price.price).multiply(fxRateToBase).setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        }
    }
}
