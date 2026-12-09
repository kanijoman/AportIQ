package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Contract tests for the listing-scoped provider boundary.
 *
 * These tests intentionally precede the production contract change (TDD RED):
 * a provider request must carry the complete resolved listing identity and
 * every returned observation must match one requested target exactly.
 */
@RunWith(RobolectricTestRunner::class)
class ListingScopedMarketPriceObservationSyncTest {
    private lateinit var database: MarketPriceObservationDatabase
    private lateinit var repository: MarketPriceObservationRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            MarketPriceObservationDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = MarketPriceObservationRepository(database.marketPriceObservationDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun sendsCompleteResolvedListingIdentityToProviderAndPersistsMatchingObservation() = runBlocking {
        val target = target()
        var receivedRequest: MarketPriceSyncRequest? = null
        val expected = observation(target)
        val sync = syncWith { request ->
            receivedRequest = request
            listOf(expected)
        }

        val result = sync.sync(setOf(target), fromEpochMillis = 90, toEpochMillis = 105)

        assertEquals(setOf(target), receivedRequest?.targets)
        assertEquals(MarketPriceSyncStatus.PERSISTED, result.status)
        assertEquals(expected, repository.observationsAsOf("provider-a", 120, 30).single())
    }

    /**
     * Characterizes the existing provider -> sync -> Room pipeline using the
     * new EODHD adapter; no new persistence behavior is introduced here.
     */
    @Test
    fun eodhdDailyCloseFlowsThroughSyncIntoListingScopedRoomStorage() = runBlocking {
        val target = MarketPriceSyncTarget(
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
        val now = java.time.Instant.parse("2026-12-06T10:00:00Z").toEpochMilli()
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { url ->
                if (url.contains("/api/v2/exchange-details/")) {
                    """{"data":{"Timezone":"Europe/London","TradingHours":{"Close":"16:30:00"},"ExchangeHolidays":{}}}"""
                } else {
                    """[{"date":"2026-12-04","close":1.2345,"adjusted_close":1.1111}]"""
                }
            },
            nowEpochMillis = { now }
        )
        val sync = MarketPriceObservationSync(
            provider = provider,
            repository = repository,
            nowEpochMillis = { now },
            maxAttempts = 1
        )

        val result = sync.sync(
            targets = setOf(target),
            fromEpochMillis = java.time.Instant.parse("2026-12-01T00:00:00Z").toEpochMilli(),
            toEpochMillis = java.time.Instant.parse("2026-12-06T23:59:59Z").toEpochMilli()
        )

        assertEquals(MarketPriceSyncStatus.PERSISTED, result.status)
        assertEquals(1, result.observationCount)
        val stored = repository.observationsAsOf("EODHD", now, 2 * 24 * 60 * 60 * 1000L).single()
        assertEquals("listing-lse", stored.listingId)
        assertEquals("instrument-vod", stored.instrumentId)
        assertEquals("GBP", stored.currency)
        assertEquals(BigDecimal("1.2345"), stored.price)
        assertEquals(MarketPriceBasis.RAW, stored.basis)
        assertEquals(
            java.time.LocalDate.parse("2026-12-04").atTime(16, 30)
                .atZone(java.time.ZoneId.of("Europe/London")).toInstant().toEpochMilli(),
            stored.observedAtEpochMillis
        )
        assertEquals(now, stored.receivedAtEpochMillis)
    }

    @Test
    fun rejectsObservationForDifferentListingEvenWhenInstrumentMatches() = runBlocking {
        val requested = target(listingId = "nasdaq", currency = "USD")
        val otherListing = observation(
            target(listingId = "xetra", currency = "EUR"),
            observedAt = 100,
            receivedAt = 110
        )

        assertRejectedWithoutPersistence(requested, otherListing)
    }

    @Test
    fun rejectsObservationWithCurrencyDifferentFromRequestedListing() = runBlocking {
        val requested = target(listingId = "nasdaq", currency = "USD")
        val wrongCurrency = observation(requested, currency = "EUR")

        assertRejectedWithoutPersistence(requested, wrongCurrency)
    }

    @Test
    fun rejectsObservationWithInstrumentDifferentFromRequestedListing() = runBlocking {
        val requested = target(instrumentId = "instrument-a")
        val wrongInstrument = observation(requested, instrumentId = "instrument-b")

        assertRejectedWithoutPersistence(requested, wrongInstrument)
    }

    @Test
    fun rejectsUnrequestedListingAndDoesNotPersistAnyPartOfBatch() = runBlocking {
        val requested = target(listingId = "nasdaq", currency = "USD")
        val valid = observation(requested)
        val unsolicited = observation(
            target(listingId = "xetra", currency = "EUR"),
            observedAt = 100,
            receivedAt = 110
        )
        val sync = syncWith { listOf(valid, unsolicited) }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { sync.sync(setOf(requested), 90, 105) }
        }

        assertTrue(repository.observationsAsOf("provider-a", 120, 30).isEmpty())
    }

    private suspend fun assertRejectedWithoutPersistence(
        requested: MarketPriceSyncTarget,
        returned: MarketPriceObservation
    ) {
        val sync = syncWith { listOf(returned) }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { sync.sync(setOf(requested), 90, 105) }
        }
        assertTrue(repository.observationsAsOf("provider-a", 120, 30).isEmpty())
    }

    private fun syncWith(
        fetch: suspend (MarketPriceSyncRequest) -> List<MarketPriceObservation>
    ) = MarketPriceObservationSync(
        provider = object : MarketPriceDataProvider {
            override val sourceId = "provider-a"
            override suspend fun fetch(request: MarketPriceSyncRequest) = fetch(request)
        },
        repository = repository,
        nowEpochMillis = { 120 },
        maxAttempts = 1
    )

    private fun target(
        listingId: String = "nasdaq",
        instrumentId: String = "instrument-a",
        currency: String = "USD"
    ) = MarketPriceSyncTarget(
        listingId = listingId,
        instrumentId = instrumentId,
        tradingCurrency = currency,
        providerId = "provider-a",
        providerSymbol = if (listingId == "xetra") "ABC.DE" else "ABC.US",
        providerExchange = if (listingId == "xetra") "XETR" else "XNAS",
        mic = if (listingId == "xetra") "XETR" else "XNAS"
    )

    private fun observation(
        target: MarketPriceSyncTarget,
        instrumentId: String = target.instrumentId,
        currency: String = target.tradingCurrency,
        observedAt: Long = 100,
        receivedAt: Long = 110
    ) = MarketPriceObservation(
        instrumentId = instrumentId,
        currency = currency,
        price = BigDecimal("12.34"),
        observedAtEpochMillis = observedAt,
        source = target.providerId,
        basis = MarketPriceBasis.RAW,
        receivedAtEpochMillis = receivedAt,
        listingId = target.listingId
    )
}
