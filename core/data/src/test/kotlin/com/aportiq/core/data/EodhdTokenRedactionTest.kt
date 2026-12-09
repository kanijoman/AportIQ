package com.aportiq.core.data

import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * #216: the EODHD token travels in the query string, and some JDK exceptions quote the URL
 * ("Server returned HTTP response code: 401 for URL: ...?api_token=..."). No exception the adapters
 * raise, nor any of its causes, may carry the token (CLAUDE.md rule 9).
 */
@RunWith(RobolectricTestRunner::class)
class EodhdTokenRedactionTest {
    private val token = "secret-token-123"
    private val leakingGet: suspend (String) -> String = { url ->
        throw IOException("Server returned HTTP response code: 401 for URL: $url")
    }
    private val leakingTransport: suspend (String) -> String = { url ->
        throw HttpTextTransportException(
            "HTTP 401", cause = IOException("for URL: $url"), statusCode = 401, retryable = false
        )
    }
    private val paperTarget =
        PaperQuoteTarget("listing-aapl", "instrument-aapl", "XNAS", "USD", "AAPL.US", "US", "America/New_York")

    @Test fun marketPriceProviderNeverExposesTheTokenRegression() = runBlocking {
        for (get in listOf(leakingGet, leakingTransport)) {
            val calls = Calls(get)
            val provider = EodhdMarketPriceProvider(apiToken = token, httpGet = calls::get, nowEpochMillis = { 0L })
            assertTransportFailureWithoutToken(calls, "EODHD EOD history request failed") {
                provider.fetch(marketRequest())
            }
        }
    }

    @Test fun paperQuoteProviderNeverExposesTheTokenRegression() = runBlocking {
        for (get in listOf(leakingGet, leakingTransport)) {
            val now = Instant.parse("2026-12-08T15:00:00Z").toEpochMilli()
            val calls = Calls(get)
            val provider = EodhdPaperQuoteProvider(
                apiToken = token, httpGet = calls::get, nowEpochMillis = { now },
                sessionWindowLookup = { _, _ -> PaperQuoteSessionWindow(now - 1_000L, now + 1_000L) },
                maxQuoteAgeMillis = 60_000L
            )
            assertTransportFailureWithoutToken(calls, "EODHD delayed quote request failed") {
                provider.fetch(paperTarget)
            }
        }
    }

    @Test fun paperSessionCalendarNeverExposesTheTokenRegression() = runBlocking {
        for (get in listOf(leakingGet, leakingTransport)) {
            val calls = Calls(get)
            val calendar =
                EodhdPaperSessionCalendar(token, httpGet = calls::get, sessionOverrideLookup = { _, _ -> null })
            val date = LocalDate.parse("2026-12-08")
            assertTransportFailureWithoutToken(calls, "EODHD paper session calendar request failed") {
                calendar.sessionWindow(paperTarget, date)
            }
        }
    }

    @Test fun sanitizedCauseKeepsTheErrorTypeAndRedactsSecretsInItsMessage() {
        val url = "https://eodhd.com/api/eod/X?api_token=$token&fmt=json"
        val original = IOException("for URL: $url", IOException("api_token=$token"))
        val sanitized = SecretRedaction.sanitizedCause(original)
        assertTrue(sanitized.message.orEmpty().contains("IOException"))
        assertTrue(sanitized.message.orEmpty().contains("api_token=***&fmt=json"))
        assertNoToken(sanitized)
    }

    /** Counts the requests, so a test cannot pass because validation failed before any transport call. */
    private class Calls(private val delegate: suspend (String) -> String) {
        var count = 0
        suspend fun get(url: String): String {
            count++
            return delegate(url)
        }
    }

    private suspend fun assertTransportFailureWithoutToken(
        calls: Calls,
        expectedMessage: String,
        call: suspend () -> Unit
    ) {
        val failure = runCatching { call() }.exceptionOrNull()
        assertTrue("the transport was never called", calls.count > 0)
        assertTrue("unexpected failure: $failure", failure is MarketPriceProviderException)
        assertEquals(expectedMessage, failure?.message)
        assertNoToken(failure)
    }

    private fun assertNoToken(failure: Throwable?) {
        assertNotNull(failure)
        generateSequence(failure) { it.cause }.forEach {
            assertFalse("${it.javaClass.simpleName} exposes the token: $it", it.toString().contains(token))
        }
    }

    private fun marketRequest() = MarketPriceSyncRequest(
        targets = setOf(
            MarketPriceSyncTarget(
                "listing-lse", "instrument-vod", "GBP", "EODHD", "VOD.LSE", "LSE", "Europe/London", "XLON", "XLON"
            )
        ),
        fromEpochMillis = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli(),
        toEpochMillis = Instant.parse("2026-12-06T23:59:59Z").toEpochMilli()
    )
}
