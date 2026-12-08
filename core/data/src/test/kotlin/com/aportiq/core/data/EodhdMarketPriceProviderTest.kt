package com.aportiq.core.data

import com.aportiq.core.domain.MarketPriceBasis
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EodhdMarketPriceProviderTest {
    private val target = MarketPriceSyncTarget(
        listingId = "listing-lse",
        instrumentId = "instrument-vod",
        tradingCurrency = "GBP",
        providerId = "EODHD",
        providerSymbol = "VOD.LSE",
        providerExchange = "LSE",
        timezone = "Europe/London",
        calendarId = "XLON"
    )

    private val request = MarketPriceSyncRequest(
        targets = setOf(target),
        fromEpochMillis = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli(),
        toEpochMillis = Instant.parse("2026-12-06T23:59:59Z").toEpochMilli()
    )

    @Test
    fun mapsRawDailyCloseToListingScopedObservationAndPreservesSessionDate() = runBlocking {
        var requestedUrl = ""
        val receivedAt = Instant.parse("2026-12-06T10:00:00Z").toEpochMilli()
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url ->
                requestedUrl = url
                """[
                    {"date":"2026-12-04","open":1.0,"high":1.3,"low":0.9,"close":1.2345,
                     "adjusted_close":1.1111,"volume":12345}
                ]"""
            },
            nowEpochMillis = { receivedAt }
        )

        val result = provider.fetch(request)

        assertEquals(1, result.size)
        val observation = result.single()
        assertEquals("listing-lse", observation.listingId)
        assertEquals("instrument-vod", observation.instrumentId)
        assertEquals("GBP", observation.currency)
        assertEquals(BigDecimal("1.2345"), observation.price)
        assertEquals(MarketPriceBasis.RAW, observation.basis)
        assertEquals("EODHD", observation.source)
        assertEquals(receivedAt, observation.receivedAtEpochMillis)
        val expectedSessionBoundary = LocalDate.parse("2026-12-04")
            .atTime(23, 59, 59, 999_000_000)
            .atZone(ZoneId.of("Europe/London"))
            .toInstant().toEpochMilli()
        assertEquals(expectedSessionBoundary, observation.observedAtEpochMillis)
        assertTrue(requestedUrl.contains("/api/eod/VOD.LSE?"))
        assertTrue(requestedUrl.contains("api_token=test-token"))
        assertTrue(requestedUrl.contains("from=2026-12-01"))
        assertTrue(requestedUrl.contains("to=2026-12-06"))
        assertTrue(requestedUrl.contains("period=d"))
        assertTrue(requestedUrl.contains("fmt=json"))
        assertFalse(requestedUrl.contains("adjusted_close"))
    }

    @Test
    fun emptyProviderResponseIsAnEmptyResult() = runBlocking {
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { "[]" },
            nowEpochMillis = { request.toEpochMillis }
        )

        assertTrue(provider.fetch(request).isEmpty())
    }

    @Test
    fun malformedProviderPayloadIsPermanentFailure() = runBlocking {
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { """[{"date":"2026-12-04","open":1.0}]""" },
            nowEpochMillis = { request.toEpochMillis }
        )

        val failure = runCatching { provider.fetch(request) }.exceptionOrNull()
        assertTrue(failure is MarketPriceProviderException)
        assertFalse((failure as MarketPriceProviderException).retryable)
    }

    @Test
    fun transientTransportFailureRemainsRetryable() = runBlocking {
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { throw HttpTextTransportException("HTTP 503", statusCode = 503, retryable = true) },
            nowEpochMillis = { request.toEpochMillis }
        )

        val failure = runCatching { provider.fetch(request) }.exceptionOrNull()
        assertTrue(failure is MarketPriceProviderException)
        assertTrue((failure as MarketPriceProviderException).retryable)
    }
}
