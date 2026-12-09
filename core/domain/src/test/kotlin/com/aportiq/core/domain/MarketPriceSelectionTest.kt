package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarketPriceSelectionTest {
    private fun price(
        value: String,
        observedAt: Long,
        receivedAt: Long,
        basis: MarketPriceBasis = MarketPriceBasis.RAW
    ) =
        MarketPriceObservation("ABC", "EUR", BigDecimal(value), observedAt, "feed", basis, receivedAt, "listing")

    @Test fun newestSessionWinsAndWithinItTheLatestRevisionReceived() {
        val prices = listOf(price("10", 5, 5), price("12", 8, 8), price("12.5", 8, 9), price("11", 7, 9))
        assertEquals(BigDecimal("12.5"), MarketPriceSelection.latestRaw(prices.asSequence(), knownAt = 10)?.price)
    }

    @Test fun ignoresAdjustedPricesAndWhatWasNotKnownYet() {
        val prices = listOf(
            price("10", 5, 5),
            price("99", 9, 9, MarketPriceBasis.SPLIT_ADJUSTED),
            price("98", 9, 11),
            price("97", 11, 11)
        )
        assertEquals(BigDecimal("10"), MarketPriceSelection.latestRaw(prices.asSequence(), knownAt = 10)?.price)
    }

    @Test fun nothingRawAndKnownMeansNoPrice() {
        assertNull(MarketPriceSelection.latestRaw(sequenceOf(price("9", 3, 3, MarketPriceBasis.UNKNOWN)), knownAt = 10))
    }
}
