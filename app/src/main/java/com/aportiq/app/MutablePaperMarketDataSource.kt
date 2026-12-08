package com.aportiq.app

import com.aportiq.core.domain.PaperMarketDataSource
import com.aportiq.core.domain.PaperMarketQuote
import java.util.concurrent.ConcurrentHashMap

/** Process-local, instrument-scoped quote cache injected into PaperBroker. */
class MutablePaperMarketDataSource : PaperMarketDataSource {
    private val quotes = ConcurrentHashMap<String, PaperMarketQuote>()

    override fun quoteFor(instrumentId: String): PaperMarketQuote? = quotes[instrumentId]

    fun update(quote: PaperMarketQuote) {
        require(quote.instrumentId.isNotBlank()) { "Quote instrument ID is required" }
        quotes[quote.instrumentId] = quote
    }

    fun clear(instrumentId: String) {
        quotes.remove(instrumentId)
    }

    fun clearAll() {
        quotes.clear()
    }
}
