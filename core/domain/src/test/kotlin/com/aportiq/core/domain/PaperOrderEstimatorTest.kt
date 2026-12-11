package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #300: the proposal shows what the order is expected to cost, on the same arithmetic the pre-trade gate uses. */
class PaperOrderEstimatorTest {
    private val policy = PaperExecutionPolicy(
        maxQuoteAgeMillis = 1L, slippageBps = BigDecimal("10"),
        fixedFee = BigDecimal("1"), proportionalFeeRate = BigDecimal("0.001")
    )

    private fun request(
        side: BrokerOrderSide = BrokerOrderSide.BUY,
        type: BrokerOrderType = BrokerOrderType.MARKET,
        limit: String? = null
    ) = BrokerOrderRequest(
        clientOrderId = "c", accountId = "acc", instrumentId = "ABC", side = side, orderType = type,
        quantity = BigDecimal("10"), limitPrice = limit?.let(::BigDecimal), currency = "USD",
        timeInForce = BrokerTimeInForce.GOOD_TIL_CANCELLED
    )

    private val quote = PaperMarketQuote(
        "ABC", "XNAS", "USD", BigDecimal("99.95"), BigDecimal("100.05"), BigDecimal("100"), BigDecimal("100"),
        1L, true, 10L
    )

    private fun amount(expected: String, actual: BigDecimal?) =
        assertEquals(expected, 0, BigDecimal(expected).compareTo(requireNotNull(actual)))

    @Test fun costsAreFixedFeePlusFeeOnSlippedNotionalPlusSlippage() {
        val costs = PaperOrderCosts.estimate(BigDecimal("10"), BigDecimal("100"), policy)
        amount("1000", costs.notional)
        // slippage 1.00; fee 1 + 1001 × 0.001 = 2.001; plus the slippage itself.
        amount("3.001", costs.costs)
    }

    @Test fun aMarketBuyIsPricedAtTheAskAndConvertedToTheBaseCurrency() {
        val estimate = requireNotNull(
            PaperOrderEstimator.estimate(request(), quote, policy, "EUR", BigDecimal("0.8"))
        )
        assertEquals(PaperOrderEstimate.PriceBasis.ASK, estimate.priceBasis)
        amount("100.05", estimate.referencePrice)
        amount("1000.50", estimate.notional)
        // slippage 1.0005; costs 1 + 1001.5005 × 0.001 + 1.0005 = 3.002; × 0.8 = 2.4016, rounded up.
        amount("2.41", estimate.costsBase)
        amount("800.40", estimate.notionalBase)
        assertEquals("EUR", estimate.baseCurrency)
    }

    @Test fun aMarketSellIsPricedAtTheBidAndALimitAtItsLimitWithoutNeedingAQuote() {
        assertEquals(
            PaperOrderEstimate.PriceBasis.BID,
            PaperOrderEstimator.estimate(request(BrokerOrderSide.SELL), quote, policy, "USD", BigDecimal.ONE)
                ?.priceBasis
        )
        val limit = requireNotNull(
            PaperOrderEstimator.estimate(
                request(type = BrokerOrderType.LIMIT, limit = "95"), null, policy, "USD", BigDecimal.ONE
            )
        )
        assertEquals(PaperOrderEstimate.PriceBasis.LIMIT, limit.priceBasis)
        amount("950", limit.notional)
    }

    @Test fun aMarketOrderWithoutQuoteHasNoEstimateAndWithoutFxOnlyTheQuoteCurrencyAmounts() {
        assertNull(PaperOrderEstimator.estimate(request(), null, policy, "EUR", BigDecimal.ONE))
        val noFx = requireNotNull(PaperOrderEstimator.estimate(request(), quote, policy, "EUR", null))
        amount("1000.50", noFx.notional)
        assertNull(noFx.notionalBase)
        assertNull(noFx.costsBase)
        assertNull(noFx.fxRateToBase)
    }
}
