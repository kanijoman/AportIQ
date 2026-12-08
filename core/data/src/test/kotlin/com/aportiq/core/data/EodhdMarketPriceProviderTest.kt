package com.aportiq.core.data

import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketSessionOverride
import com.aportiq.core.domain.MarketSessionOverrideType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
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

    private val standardExchangeDetails = """
        {"data":{
          "Name":"London Exchange",
          "Code":"LSE",
          "Timezone":"Europe/London",
          "TradingHours":{"Open":"08:00:00","Close":"16:30:00","WorkingDays":"Mon,Tue,Wed,Thu,Fri"},
          "ExchangeHolidays":{}
        }}
    """.trimIndent()

    private val dailyBar = """
        [
          {"date":"2026-12-04","open":1.0,"high":1.3,"low":0.9,"close":1.2345,
           "adjusted_close":1.1111,"volume":12345}
        ]
    """.trimIndent()

    @Test
    fun mapsRawDailyCloseToListingScopedObservationAtExchangeSessionClose() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        var dailyResponseReceived = false
        val receivedAt = Instant.parse("2026-12-06T10:00:00Z").toEpochMilli()
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url ->
                requestedUrls += url
                if (url.contains("/api/v2/exchange-details/")) standardExchangeDetails
                else dailyBar.also { dailyResponseReceived = true }
            },
            nowEpochMillis = {
                assertTrue("Receipt time must be captured after the EOD response", dailyResponseReceived)
                receivedAt
            }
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
        val expectedSessionClose = LocalDate.parse("2026-12-04")
            .atTime(LocalTime.parse("16:30:00"))
            .atZone(ZoneId.of("Europe/London"))
            .toInstant().toEpochMilli()
        assertEquals(expectedSessionClose, observation.observedAtEpochMillis)
        assertTrue(requestedUrls.any { it.contains("/api/eod/VOD.LSE?") })
        assertTrue(requestedUrls.any { it.contains("/api/v2/exchange-details/LSE?") })
        assertTrue(requestedUrls.all { it.contains("api_token=test-token") })
        assertTrue(requestedUrls.any { it.contains("from=2026-12-01") })
        assertTrue(requestedUrls.any { it.contains("to=2026-12-06") })
        assertTrue(requestedUrls.any { it.contains("period=d") })
        assertTrue(requestedUrls.any { it.contains("fmt=json") })
        assertFalse(requestedUrls.any { it.contains("adjusted_close") })
    }

    @Test
    fun usesEarlyCloseTimeFromExchangeHolidayCalendar() = runBlocking {
        val earlyCloseDetails = """
            {"data":{
              "Timezone":"Europe/London",
              "TradingHours":{"Open":"08:00:00","Close":"16:30:00","WorkingDays":"Mon,Tue,Wed,Thu,Fri"},
              "ExchangeHolidays":{"2026-12-04":{"Holiday":"Special session","Type":"EarlyClose","EarlyClose":"12:30:00"}}
            }}
        """.trimIndent()
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url ->
                if (url.contains("/api/v2/exchange-details/")) earlyCloseDetails else dailyBar
            },
            nowEpochMillis = { Instant.parse("2026-12-06T10:00:00Z").toEpochMilli() }
        )

        val observation = provider.fetch(request).single()

        val expectedEarlyClose = LocalDate.parse("2026-12-04")
            .atTime(LocalTime.parse("12:30:00"))
            .atZone(ZoneId.of("Europe/London"))
            .toInstant().toEpochMilli()
        assertEquals(expectedEarlyClose, observation.observedAtEpochMillis)
    }

    @Test
    fun emptyProviderResponseIsAnEmptyResultWithoutExchangeMetadataRequest() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url -> requestedUrls += url; "[]" },
            nowEpochMillis = { request.toEpochMillis }
        )

        assertTrue(provider.fetch(request).isEmpty())
        assertEquals(1, requestedUrls.size)
        assertFalse(requestedUrls.any { it.contains("exchange-details") })
    }

    @Test
    fun malformedProviderPayloadIsPermanentFailure() = runBlocking {
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url ->
                if (url.contains("/api/v2/exchange-details/")) standardExchangeDetails
                else """[{"date":"2026-12-04","open":1.0}]"""
            },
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
