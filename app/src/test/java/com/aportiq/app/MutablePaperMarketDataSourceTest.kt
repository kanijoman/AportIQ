package com.aportiq.app

import com.aportiq.core.domain.PaperMarketQuote
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun supportsExplicitInvalidationWhenListingSelectionChanges() {
        val source = MutablePaperMarketDataSource()
        source.update(quote("a", "10"))
        source.clear("a")
        assertNull(source.quoteFor("a"))
        source.update(quote("b", "20"))
        source.clearAll()
        assertNull(source.quoteFor("b"))
    }
}
