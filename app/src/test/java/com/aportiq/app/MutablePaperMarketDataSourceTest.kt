package com.aportiq.app

import com.aportiq.core.domain.PaperMarketQuote
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MutablePaperMarketDataSourceTest {
    private fun quote(instrumentId: String, bid: String) = PaperMarketQuote(
        instrumentId = instrumentId,
        marketId = "XNAS",
        currency = "USD",
        bidPrice = BigDecimal(bid),
        askPrice = BigDecimal(bid).add(BigDecimal("0.01")),
        bidAvailableQuantity = BigDecimal("10"),
        askAvailableQuantity = BigDecimal("12"),
        observedAtEpochMillis = 100L,
        sessionOpen = true,
        sessionClosesAtEpochMillis = 200L
    )

    @Test
    fun storesLatestQuotePerInstrumentAndDoesNotLeakAcrossInstruments() {
        val source = MutablePaperMarketDataSource()
        source.update(quote("a", "10"))
        source.update(quote("b", "20"))
        source.update(quote("a", "11"))

        assertEquals(BigDecimal("11"), source.quoteFor("a")?.bidPrice)
        assertEquals(BigDecimal("20"), source.quoteFor("b")?.bidPrice)
    }

    @Test
    fun quoteIsAvailableOnlyForTheExactListingThatProducedIt() {
        val source = MutablePaperMarketDataSource()
        source.update("listing-xnas", quote("a", "10"))

        assertEquals(BigDecimal("10"), source.quoteForListing("a", "listing-xnas")?.bidPrice)
        assertNull(source.quoteForListing("a", "listing-xnys"))
        assertEquals("listing-xnas", source.listingIdFor("a"))

        source.update("listing-xnys", quote("a", "20"))
        assertNull(source.quoteForListing("a", "listing-xnas"))
        assertEquals(BigDecimal("20"), source.quoteForListing("a", "listing-xnys")?.bidPrice)
    }

    @Test
    fun supportsExplicitInvalidationWhenListingSelectionChanges() {
        val source = MutablePaperMarketDataSource()
        source.update(quote("a", "10"))
        source.clear("a")
        assertNull(source.quoteFor("a"))
        source.update(quote("b", "20"))
        source.clearAll()
        assertNull(source.quoteFor("b"))
    }

    @Test
    fun reportsQuotesStoredWithoutListingIdentity() {
        val source = MutablePaperMarketDataSource()
        assertFalse(source.hasQuoteWithoutListing("a"))
        source.update(quote("a", "10"))
        assertTrue(source.hasQuoteWithoutListing("a"))
        source.update("listing-xnas", quote("a", "10"))
        assertFalse(source.hasQuoteWithoutListing("a"))
    }
}
