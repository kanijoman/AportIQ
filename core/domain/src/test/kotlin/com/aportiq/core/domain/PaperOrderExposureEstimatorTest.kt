package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #300: a pending proposal shows how it moves the instrument and portfolio exposure, on the gate's own basis. */
class PaperOrderExposureEstimatorTest {
    private fun bd(value: String) = BigDecimal(value)
    private fun amount(expected: String, actual: BigDecimal?) =
        assertEquals("expected $expected but was $actual", 0, bd(expected).compareTo(requireNotNull(actual)))

    private val valuation = PortfolioPerformanceSnapshot(
        baseCurrency = "EUR", valuationAtEpochMillis = 1L, fxSelectionPolicyVersion = "fx-1",
        cashValueBase = bd("13000"), marketValueBase = bd("7000"), totalEquityBase = bd("20000"),
        openCostBasisBase = bd("6000"), realizedPnlBase = BigDecimal.ZERO, unrealizedPnlBase = bd("1000"),
        feesBase = BigDecimal.ZERO, externalFlowsBase = bd("14000"),
        marketDataUsed = listOf(
            MarketPriceObservation("ABC", "USD", bd("100"), 1L, "EODHD", listingId = "listing-xnas")
        ),
        fxDataUsed = emptyList(),
        positionExposuresBase = listOf(
            PositionExposureValue("ABC", "listing-xnas", "USD", bd("4000")),
            PositionExposureValue("XYZ", "listing-xetr", "EUR", bd("3000"))
        )
    )

    private fun request(
        side: BrokerOrderSide,
        quantity: String = "10",
        instrument: String = "ABC"
    ) = BrokerOrderRequest(
        "c", "acc", instrument, side, BrokerOrderType.LIMIT, bd(quantity), bd("100"), null, "USD",
        BrokerTimeInForce.GOOD_TIL_CANCELLED
    )

    private fun impact(
        request: BrokerOrderRequest,
        notionalBase: String? = "900.00",
        fx: String? = "0.9",
        listing: String = "listing-xnas"
    ) = PaperOrderExposureEstimator.estimate(
        request, listing, notionalBase?.let(::bd), fx?.let(::bd), valuation
    )

    @Test fun aBuyAddsItsBaseValueToTheInstrumentAndTheInvestedExposure() {
        val result = requireNotNull(impact(request(BrokerOrderSide.BUY)))
        assertEquals("EUR", result.baseCurrency)
        amount("4000", result.instrumentBefore)
        amount("4900", result.instrumentAfter)
        amount("7000", result.portfolioBefore)
        amount("7900", result.portfolioAfter)
        amount("20000", result.equityBase)
        amount("0.2450", result.instrumentFractionAfter)
        amount("0.2000", result.instrumentFractionBefore)
        amount("0.3950", result.portfolioFractionAfter)
    }

    @Test fun aSellRemovesTheUnitsAtThePriceTheValuationUsedAndNeverGoesBelowZero() {
        val result = requireNotNull(impact(request(BrokerOrderSide.SELL, quantity = "10")))
        // 10 units × 100 USD × 0.9 = 900 EUR, whatever the limit price of the order.
        amount("3100", result.instrumentAfter)
        amount("6100", result.portfolioAfter)
        val oversold = requireNotNull(impact(request(BrokerOrderSide.SELL, quantity = "1000")))
        amount("0", oversold.instrumentAfter)
        amount("0", oversold.portfolioAfter)
    }

    @Test fun anInstrumentNotHeldStartsFromZero() {
        val result = requireNotNull(impact(request(BrokerOrderSide.BUY, instrument = "NEW"), listing = "listing-new"))
        amount("0", result.instrumentBefore)
        amount("900", result.instrumentAfter)
    }

    @Test fun withoutABaseValueOrEquityOrAValuedPriceForASaleThereIsNoImpact() {
        assertNull(impact(request(BrokerOrderSide.BUY), notionalBase = null))
        assertNull(impact(request(BrokerOrderSide.SELL), listing = "listing-other"))
        val broke = valuation.copy(totalEquityBase = BigDecimal.ZERO)
        assertNull(
            PaperOrderExposureEstimator.estimate(
                request(BrokerOrderSide.BUY), "listing-xnas", bd("900"), bd("0.9"), broke
            )
        )
    }

    @Test fun aSaleNeedsTheFxRateToValueTheUnitsSold() {
        assertNull(impact(request(BrokerOrderSide.SELL), fx = null))
    }
}
