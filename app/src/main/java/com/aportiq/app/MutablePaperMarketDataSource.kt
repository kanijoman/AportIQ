package com.aportiq.app

import com.aportiq.core.domain.PaperMarketDataSource
import com.aportiq.core.domain.PaperMarketQuote
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-local quote cache. The broker still resolves by instrument, but the
 * selected listing is retained alongside every quote so the execution session
 * can fail closed when an order refers to another listing of that instrument.
 */
class MutablePaperMarketDataSource : PaperMarketDataSource {
    private data class ListingQuote(
        val listingId: String?,
        val quote: PaperMarketQuote
    )

    private val quotes = ConcurrentHashMap<String, ListingQuote>()

    override fun quoteFor(instrumentId: String): PaperMarketQuote? = quotes[instrumentId]?.quote

    fun update(quote: PaperMarketQuote) {
        require(quote.instrumentId.isNotBlank()) { "Quote instrument ID is required" }
        quotes[quote.instrumentId] = ListingQuote(null, quote)
    }

    fun update(listingId: String, quote: PaperMarketQuote) {
        require(listingId.isNotBlank()) { "Quote listing ID is required" }
        require(quote.instrumentId.isNotBlank()) { "Quote instrument ID is required" }
        require(quote.marketId.isNotBlank()) { "Quote MIC is required" }
        quotes[quote.instrumentId] = ListingQuote(listingId, quote)
    }

    fun quoteForListing(instrumentId: String, listingId: String): PaperMarketQuote? =
        quotes[instrumentId]?.takeIf { it.listingId == listingId }?.quote

    fun listingIdFor(instrumentId: String): String? = quotes[instrumentId]?.listingId

    fun hasQuoteWithoutListing(instrumentId: String): Boolean =
        quotes[instrumentId]?.let { it.listingId == null } ?: false

    fun clear(instrumentId: String) {
        quotes.remove(instrumentId)
    }

    fun clearAll() {
        quotes.clear()
    }
}
