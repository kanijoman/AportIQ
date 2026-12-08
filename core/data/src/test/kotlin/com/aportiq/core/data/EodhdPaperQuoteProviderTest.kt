package com.aportiq.core.data

import com.aportiq.core.domain.PaperMarketQuote
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EodhdPaperQuoteProviderTest {
    private val now = Instant.parse("2026-12-08T15:00:00Z").toEpochMilli()
    private val target = PaperQuoteTarget(
        listingId = "listing-aapl",
        instrumentId = "instrument-aapl",
        mic = "XNAS",
        tradingCurrency = "USD",
        providerSymbol = "AAPL.US",
        providerExchange = "US",
        timezone = "America/New_York"
    )
    private val window = PaperQuoteSessionWindow(
        opensAtEpochMillis = Instant.parse("2026-12-08T14:30:00Z").toEpochMilli(),
        closesAtEpochMillis = Instant.parse("2026-12-08T21:00:00Z").toEpochMilli()
    )
    private val payload = """
        {
          "meta":{"count":1},
          "data":{
            "AAPL.US":{
              "symbol":"AAPL.US","exchange":"XNAS","currency":"USD",
              "bidPrice":199.95,"bidSize":120,"bidTime":1796741960000,
              "askPrice":200.05,"askSize":80,"askTime":1796741970000,
              "timestamp":1796742000
            }
          },
          "links":{"next":null}
        }
    """.trimIndent()

    private fun provider(
        response: String = payload,
        clock: Long = now,
        session: PaperQuoteSessionWindow? = window,
        maxAge: Long = 20 * 60 * 1_000L,
        requested: MutableList<String> = mutableListOf()
    ) = EodhdPaperQuoteProvider(
        apiToken = "test-token",
        httpGet = { url -> requested += url; response },
        nowEpochMillis = { clock },
        sessionWindowLookup = { requestedTarget, date ->
            assertEquals(target.listingId, requestedTarget.listingId)
            assertEquals(Instant.ofEpochMilli(now).atZone(java.time.ZoneId.of(target.timezone)).toLocalDate(), date)
            session
        },
        maxQuoteAgeMillis = maxAge
    )

    @Test
    fun mapsVerifiedUsBidAskSizesAndEventTimesToPaperQuote() = runBlocking {
        val urls = mutableListOf<String>()
        val quote = requireNotNull(provider(requested = urls).fetch(target))

        assertEquals("instrument-aapl", quote.instrumentId)
        assertEquals("XNAS", quote.marketId)
        assertEquals("USD", quote.currency)
        assertEquals(java.math.BigDecimal("199.95"), quote.bidPrice)
        assertEquals(java.math.BigDecimal("200.05"), quote.askPrice)
        assertEquals(java.math.BigDecimal("120"), quote.bidAvailableQuantity)
        assertEquals(java.math.BigDecimal("80"), quote.askAvailableQuantity)
        assertEquals(1796741960000L, quote.observedAtEpochMillis)
        assertEquals(1796741960000L, quote.bidObservedAtEpochMillis)
        assertEquals(1796741970000L, quote.askObservedAtEpochMillis)
        assertEquals("EODHD_US_DELAYED", quote.source)
        assertTrue(quote.sessionOpen)
        assertEquals(window.closesAtEpochMillis, quote.sessionClosesAtEpochMillis)
        assertTrue(urls.single().startsWith("https://eodhd.com/api/us-quote-delayed?"))
        assertTrue(urls.single().contains("s=AAPL.US"))
        assertTrue(urls.single().contains("api_token=test-token"))
    }

    @Test
    fun returnsNullWhenProviderDoesNotResolveRequestedSymbol() = runBlocking {
        val quote = provider(
            response = """{"meta":{"count":0},"data":{},"links":{"next":null}}"""
        ).fetch(target)
        assertNull(quote)
    }

    @Test
    fun rejectsExchangeOrCurrencyMismatchInsteadOfApplyingAnotherListingsQuote() = runBlocking {
        val wrongExchange = payload.replace("\"exchange\":\"XNAS\"", "\"exchange\":\"XNYS\"")
        val exchangeFailure = runCatching { provider(response = wrongExchange).fetch(target) }.exceptionOrNull()
        assertTrue(exchangeFailure is MarketPriceProviderException)
        assertFalse((exchangeFailure as MarketPriceProviderException).retryable)

        val wrongCurrency = payload.replace("\"currency\":\"USD\"", "\"currency\":\"EUR\"")
        val currencyFailure = runCatching { provider(response = wrongCurrency).fetch(target) }.exceptionOrNull()
        assertTrue(currencyFailure is MarketPriceProviderException)
        assertFalse((currencyFailure as MarketPriceProviderException).retryable)
    }

    @Test
    fun rejectsStaleBidOrAskIndependently() = runBlocking {
        val staleBid = payload.replace("1796741960000", "1796740000000")
        val bidFailure = runCatching { provider(response = staleBid).fetch(target) }.exceptionOrNull()
        assertTrue(bidFailure is MarketPriceProviderException)
        assertFalse((bidFailure as MarketPriceProviderException).retryable)

        val staleAsk = payload.replace("1796741970000", "1796740000000")
        val askFailure = runCatching { provider(response = staleAsk).fetch(target) }.exceptionOrNull()
        assertTrue(askFailure is MarketPriceProviderException)
        assertFalse((askFailure as MarketPriceProviderException).retryable)

        val staleSnapshot = payload.replace("\"timestamp\":1796742000", "\"timestamp\":1796740000")
        val snapshotFailure = runCatching { provider(response = staleSnapshot).fetch(target) }.exceptionOrNull()
        assertTrue(snapshotFailure is MarketPriceProviderException)
        assertFalse((snapshotFailure as MarketPriceProviderException).retryable)
    }

    @Test
    fun rejectsFutureOrNonPositiveQuoteFields() = runBlocking {
        val future = payload.replace("1796741970000", (now + 1_000L).toString())
        assertTrue(runCatching { provider(response = future).fetch(target) }.exceptionOrNull() is MarketPriceProviderException)

        val zeroSize = payload.replace("\"askSize\":80", "\"askSize\":0")
        assertTrue(runCatching { provider(response = zeroSize).fetch(target) }.exceptionOrNull() is MarketPriceProviderException)

        val crossed = payload.replace("\"askPrice\":200.05", "\"askPrice\":199.90")
        assertTrue(runCatching { provider(response = crossed).fetch(target) }.exceptionOrNull() is MarketPriceProviderException)
    }

    @Test
    fun rejectsFreshBidAskEventsThatPrecedeTheRegularSessionOpen() = runBlocking {
        val preMarket = payload
            .replace("1796741960000", "1796741700000")
            .replace("1796741970000", "1796741730000")
        val session = window.copy(opensAtEpochMillis = now - 60_000L)
        val failure = runCatching { provider(response = preMarket, session = session).fetch(target) }.exceptionOrNull()
        assertTrue(failure is MarketPriceProviderException)
        assertFalse((failure as MarketPriceProviderException).retryable)
    }

    @Test
    fun failsClosedWhenAuthoritativeSessionWindowIsUnavailable() = runBlocking {
        val failure = runCatching { provider(session = null).fetch(target) }.exceptionOrNull()
        assertTrue(failure is MarketPriceProviderException)
        assertFalse((failure as MarketPriceProviderException).retryable)
    }

    @Test
    fun returnsQuoteMarkedClosedOutsideResolvedRegularSession() = runBlocking {
        val closed = window.copy(closesAtEpochMillis = now - 1L)
        val quote: PaperMarketQuote = requireNotNull(provider(session = closed).fetch(target))
        assertFalse(quote.sessionOpen)
        assertEquals(closed.closesAtEpochMillis, quote.sessionClosesAtEpochMillis)
    }
}
