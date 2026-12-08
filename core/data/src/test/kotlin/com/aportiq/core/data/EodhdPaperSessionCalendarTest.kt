package com.aportiq.core.data

import com.aportiq.core.domain.MarketSessionOverride
import com.aportiq.core.domain.MarketSessionOverrideType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EodhdPaperSessionCalendarTest {
    private val date = LocalDate.parse("2026-12-08")
    private val target = PaperQuoteTarget(
        listingId = "listing-aapl",
        instrumentId = "instrument-aapl",
        mic = "XNAS",
        tradingCurrency = "USD",
        providerSymbol = "AAPL.US",
        providerExchange = "US",
        timezone = "America/New_York"
    )
    private val regularHours = """
        {"data":{
          "Timezone":"America/New_York",
          "TradingHours":{"Open":"09:30:00","Close":"16:00:00","WorkingDays":"Mon,Tue,Wed,Thu,Fri"},
          "ExchangeHolidays":{}
        }}
    """.trimIndent()

    private fun calendar(
        body: String = regularHours,
        sessionOverride: MarketSessionOverride? = null,
        urls: MutableList<String> = mutableListOf()
    ) = EodhdPaperSessionCalendar(
        apiToken = "test-token",
        httpGet = { url -> urls += url; body },
        sessionOverrideLookup = { mic, sessionDate ->
            assertEquals(target.mic, mic)
            assertEquals(date, sessionDate)
            sessionOverride
        }
    )

    @Test
    fun resolvesRegularUsSessionFromExchangeTimezoneAndHours() = runBlocking {
        val urls = mutableListOf<String>()
        val window = requireNotNull(calendar(urls = urls).sessionWindow(target, date))
        val zone = ZoneId.of("America/New_York")
        assertEquals(date.atTime(LocalTime.of(9, 30)).atZone(zone).toInstant().toEpochMilli(), window.opensAtEpochMillis)
        assertEquals(date.atTime(LocalTime.of(16, 0)).atZone(zone).toInstant().toEpochMilli(), window.closesAtEpochMillis)
        assertTrue(urls.single().contains("/api/v2/exchange-details/US?"))
        assertTrue(urls.single().contains("api_token=test-token"))
    }

    @Test
    fun returnsNullOnWeekendAndOfficialExchangeHoliday() = runBlocking {
        val weekend = calendar().sessionWindow(target, LocalDate.parse("2026-12-12"))
        assertNull(weekend)

        val holidayBody = regularHours.replace(
            "\"ExchangeHolidays\":{}",
            "\"ExchangeHolidays\":{\"2026-12-08\":{\"Holiday\":\"Closure\",\"Type\":\"Official\"}}"
        )
        assertNull(calendar(body = holidayBody).sessionWindow(target, date))
    }

    @Test
    fun appliesProviderEarlyCloseAndThenOfficialOverride() = runBlocking {
        val earlyBody = regularHours.replace(
            "\"ExchangeHolidays\":{}",
            "\"ExchangeHolidays\":{\"2026-12-08\":{\"Holiday\":\"Special\",\"Type\":\"EarlyClose\",\"EarlyClose\":\"13:00:00\"}}"
        )
        val providerWindow = requireNotNull(calendar(body = earlyBody).sessionWindow(target, date))
        val zone = ZoneId.of("America/New_York")
        assertEquals(date.atTime(13, 0).atZone(zone).toInstant().toEpochMilli(), providerWindow.closesAtEpochMillis)

        val earlyCloseOverride = MarketSessionOverride(
            id = "xnas-early-close",
            exchangeCode = "XNAS",
            sessionDate = date,
            type = MarketSessionOverrideType.EARLY_CLOSE,
            finalCloseTimeLocal = LocalTime.of(12, 15),
            operatorBulletinUrl = "https://www.nasdaq.com/market-activity/stock-market-holiday-schedule",
            announcedAtEpochMillis = Instant.parse("2026-12-08T10:00:00Z").toEpochMilli(),
            recordedAtEpochMillis = Instant.parse("2026-12-08T10:01:00Z").toEpochMilli()
        )
        val overrideWindow = requireNotNull(calendar(body = earlyBody, sessionOverride = earlyCloseOverride).sessionWindow(target, date))
        assertEquals(date.atTime(12, 15).atZone(zone).toInstant().toEpochMilli(), overrideWindow.closesAtEpochMillis)
    }

    @Test
    fun fullClosureAndSuspensionWithoutConfirmedCloseFailClosed() = runBlocking {
        val fullClosure = MarketSessionOverride(
            id = "xnas-closure",
            exchangeCode = "XNAS",
            sessionDate = date,
            type = MarketSessionOverrideType.FULL_CLOSURE,
            finalCloseTimeLocal = null,
            operatorBulletinUrl = "https://www.nasdaq.com/market-activity/stock-market-holiday-schedule",
            announcedAtEpochMillis = 1L,
            recordedAtEpochMillis = 2L
        )
        assertNull(calendar(sessionOverride = fullClosure).sessionWindow(target, date))

        val suspension = fullClosure.copy(
            id = "xnas-suspension",
            type = MarketSessionOverrideType.SUSPENSION
        )
        assertNull(calendar(sessionOverride = suspension).sessionWindow(target, date))
    }

    @Test
    fun rejectsExchangeCalendarWithUnexpectedTimezoneOrMissingWorkingDays() = runBlocking {
        val wrongZone = regularHours.replace("America/New_York", "Europe/London")
        val zoneFailure = runCatching { calendar(body = wrongZone).sessionWindow(target, date) }.exceptionOrNull()
        assertTrue(zoneFailure is MarketPriceProviderException)

        val missingDays = regularHours.replace(",\"WorkingDays\":\"Mon,Tue,Wed,Thu,Fri\"", "")
        val daysFailure = runCatching { calendar(body = missingDays).sessionWindow(target, date) }.exceptionOrNull()
        assertTrue(daysFailure is MarketPriceProviderException)
    }
}
