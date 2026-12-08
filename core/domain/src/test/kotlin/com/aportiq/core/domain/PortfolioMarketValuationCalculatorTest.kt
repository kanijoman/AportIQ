package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioMarketValuationCalculatorTest {
    private val now = 1_800_000_000_000L
    private fun d(value: String) = BigDecimal(value)

    @Test
    fun valuesOnlyTheExactRawListingAndKeepsCurrencySubtotalsSeparate() {
        val snapshot = PortfolioSnapshot(
            cashByCurrency = mapOf("EUR" to d("100"), "USD" to d("25")),
            positions = mapOf(
                "listing-xnas" to Position("instrument-abc", d("2"), d("40"), "USD", "listing-xnas"),
                "listing-xlon" to Position("instrument-abc", d("3"), d("30"), "GBP", "listing-xlon")
            )
        )
        val observations = listOf(
            MarketPriceObservation("instrument-abc", "USD", d("50"), now - 1_000, "EODHD", MarketPriceBasis.RAW, now - 900, "listing-xnas"),
            MarketPriceObservation("instrument-abc", "USD", d("999"), now - 500, "EODHD", MarketPriceBasis.RAW, now - 400, "other-listing"),
            MarketPriceObservation("instrument-abc", "GBP", d("35"), now - 1_000, "EODHD", MarketPriceBasis.RAW, now - 900, "listing-xlon")
        )

        val result = PortfolioMarketValuationCalculator.calculate(snapshot, observations, now, 86_400_000L)

        assertEquals(d("125"), result.byCurrency.getValue("USD").totalEquity)
        assertEquals(d("100"), result.byCurrency.getValue("EUR").totalEquity)
        assertEquals(d("105"), result.byCurrency.getValue("GBP").totalEquity)
        assertEquals(d("100"), result.byCurrency.getValue("USD").positionsMarketValue)
        assertEquals(emptySet<String>(), result.missingPriceListingIds)
    }

    @Test
    fun excludesAdjustedStaleFutureAndNotYetReceivedObservations() {
        val snapshot = PortfolioSnapshot(
            cashByCurrency = emptyMap(),
            positions = mapOf("listing-xnas" to Position("instrument-abc", d("1"), d("10"), "USD", "listing-xnas"))
        )
        val observations = listOf(
            MarketPriceObservation("instrument-abc", "USD", d("20"), now - 1, "EODHD", MarketPriceBasis.SPLIT_ADJUSTED, now - 1, "listing-xnas"),
            MarketPriceObservation("instrument-abc", "USD", d("21"), now - 200_000, "EODHD", MarketPriceBasis.RAW, now - 199_000, "listing-xnas"),
            MarketPriceObservation("instrument-abc", "USD", d("22"), now + 1, "EODHD", MarketPriceBasis.RAW, now + 2, "listing-xnas"),
            MarketPriceObservation("instrument-abc", "USD", d("23"), now - 100, "EODHD", MarketPriceBasis.RAW, now + 1, "listing-xnas")
        )

        val result = PortfolioMarketValuationCalculator.calculate(snapshot, observations, now, 60_000L)

        assertTrue(result.byCurrency.isEmpty())
        assertEquals(setOf("listing-xnas"), result.missingPriceListingIds)
    }

    @Test
    fun reportsPositionsWithoutListingOrFreshPriceAsUnpriced() {
        val snapshot = PortfolioSnapshot(
            cashByCurrency = mapOf("EUR" to d("10")),
            positions = mapOf(
                "legacy" to Position("legacy-instrument", d("1"), d("5"), "EUR", null),
                "listing-xnas" to Position("instrument-abc", d("1"), d("10"), "USD", "listing-xnas")
            )
        )

        val result = PortfolioMarketValuationCalculator.calculate(snapshot, emptyList(), now, 1_000L)

        assertEquals(d("10"), result.byCurrency.getValue("EUR").totalEquity)
        assertFalse(result.byCurrency.containsKey("USD"))
        assertEquals(setOf("legacy", "listing-xnas"), result.missingPriceListingIds)
    }
}
