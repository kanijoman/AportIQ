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
import org.junit.Assert.assertThrows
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
        calendarId = "XLON",
        mic = "XLON"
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
    fun authoritativeFullClosureOverridesNormalExchangeCalendarAndDropsDailyBar() = runBlocking {
        val override = MarketSessionOverride(
            id = "lse-2026-12-04-closure",
            exchangeCode = "XLON",
            sessionDate = LocalDate.parse("2026-12-04"),
            type = MarketSessionOverrideType.FULL_CLOSURE,
            finalCloseTimeLocal = null,
            operatorBulletinUrl = "https://www.londonstockexchange.com/announcements/emergency-closure",
            governmentDecreeUrl = "https://www.gov.uk/emergency-market-closure",
            announcedAtEpochMillis = Instant.parse("2026-12-04T06:00:00Z").toEpochMilli(),
            recordedAtEpochMillis = Instant.parse("2026-12-04T06:05:00Z").toEpochMilli()
        )
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url -> if (url.contains("/api/v2/exchange-details/")) standardExchangeDetails else dailyBar },
            nowEpochMillis = { Instant.parse("2026-12-06T10:00:00Z").toEpochMilli() },
            // #204: the EOD path looks overrides up by MIC, like the paper path; the EODHD code (LSE) is not a key.
            sessionOverrideLookup = { mic, date ->
                assertEquals("XLON", mic)
                if (date == override.sessionDate) override else null
            }
        )

        assertTrue(provider.fetch(request).isEmpty())
    }

    @Test
    fun officialEarlyCloseOverridesConflictingEodhdCalendarTime() = runBlocking {
        val eodhdEarlyClose = """
            {"data":{
              "Timezone":"Europe/London",
              "TradingHours":{"Open":"08:00:00","Close":"16:30:00","WorkingDays":"Mon,Tue,Wed,Thu,Fri"},
              "ExchangeHolidays":{"2026-12-04":{"Holiday":"Scheduled special session","Type":"EarlyClose","EarlyClose":"12:30:00"}}
            }}
        """.trimIndent()
        val override = MarketSessionOverride(
            id = "lse-2026-12-04-government-close",
            exchangeCode = "XLON",
            sessionDate = LocalDate.parse("2026-12-04"),
            type = MarketSessionOverrideType.EARLY_CLOSE,
            finalCloseTimeLocal = LocalTime.parse("11:15:00"),
            operatorBulletinUrl = "https://www.londonstockexchange.com/announcements/early-close",
            governmentDecreeUrl = "https://www.gov.uk/market-hours-decree",
            announcedAtEpochMillis = Instant.parse("2026-12-04T09:00:00Z").toEpochMilli(),
            recordedAtEpochMillis = Instant.parse("2026-12-04T09:02:00Z").toEpochMilli()
        )
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url -> if (url.contains("/api/v2/exchange-details/")) eodhdEarlyClose else dailyBar },
            nowEpochMillis = { Instant.parse("2026-12-06T10:00:00Z").toEpochMilli() },
            sessionOverrideLookup = { _, _ -> override }
        )

        val observation = provider.fetch(request).single()
        val expected = LocalDate.parse("2026-12-04").atTime(LocalTime.parse("11:15:00"))
            .atZone(ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        assertEquals(expected, observation.observedAtEpochMillis)
    }

    @Test
    fun suspensionWithoutConfirmedFinalCloseDoesNotPublishDailyBar() = runBlocking {
        val override = MarketSessionOverride(
            id = "lse-2026-12-04-suspension",
            exchangeCode = "XLON",
            sessionDate = LocalDate.parse("2026-12-04"),
            type = MarketSessionOverrideType.SUSPENSION,
            finalCloseTimeLocal = null,
            operatorBulletinUrl = "https://www.londonstockexchange.com/announcements/suspension",
            announcedAtEpochMillis = Instant.parse("2026-12-04T10:00:00Z").toEpochMilli(),
            recordedAtEpochMillis = Instant.parse("2026-12-04T10:01:00Z").toEpochMilli()
        )
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url -> if (url.contains("/api/v2/exchange-details/")) standardExchangeDetails else dailyBar },
            nowEpochMillis = { Instant.parse("2026-12-06T10:00:00Z").toEpochMilli() },
            sessionOverrideLookup = { _, _ -> override }
        )

        assertTrue(provider.fetch(request).isEmpty())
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

    /** #291: the volume of the session travels with the RAW close for the liquidity rule. */
    @Test
    fun keepsTheSessionVolumeWithTheRawCloseAndRejectsANegativeOne() = runBlocking {
        val provider = { bars: String ->
            EodhdMarketPriceProvider(
                apiToken = "test-token",
                httpGet = { url -> if (url.contains("/api/v2/exchange-details/")) standardExchangeDetails else bars },
                nowEpochMillis = { Instant.parse("2026-12-06T10:00:00Z").toEpochMilli() }
            )
        }
        assertEquals(0, BigDecimal("12345").compareTo(provider(dailyBar).fetch(request).single().volume))

        val withoutVolume = """[{"date":"2026-12-04","close":1.2345}]"""
        assertEquals(null, provider(withoutVolume).fetch(request).single().volume)

        val negative = """[{"date":"2026-12-04","close":1.2345,"volume":-1}]"""
        val failure = assertThrows(MarketPriceProviderException::class.java) {
            runBlocking { provider(negative).fetch(request) }
        }
        assertTrue(failure.message.orEmpty().contains("EODHD volume cannot be negative"))
        assertFalse(failure.retryable)
    }
}
