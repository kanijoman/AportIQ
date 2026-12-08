package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ListingStatus
import com.aportiq.core.domain.ProviderInstrumentMapping
import com.aportiq.core.domain.ProviderMappingStatus
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EodhdMarketPriceSyncUseCaseTest {
    private lateinit var portfolioDatabase: PortfolioDatabase
    private lateinit var marketDatabase: MarketPriceObservationDatabase
    private lateinit var portfolioRepository: PortfolioRepository
    private lateinit var marketRepository: MarketPriceObservationRepository

    private val now = Instant.parse("2026-12-06T10:00:00Z").toEpochMilli()
    private val from = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli()
    private val to = Instant.parse("2026-12-06T23:59:59Z").toEpochMilli()

    @Before
    fun setUp() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        portfolioDatabase = Room.inMemoryDatabaseBuilder(
            context, PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        marketDatabase = Room.inMemoryDatabaseBuilder(
            context, MarketPriceObservationDatabase::class.java
        ).allowMainThreadQueries().build()
        portfolioRepository = PortfolioRepository(portfolioDatabase.portfolioDao())
        marketRepository = MarketPriceObservationRepository(marketDatabase.marketPriceObservationDao())

        portfolioDatabase.portfolioDao().insertInstrument(
            InstrumentEntity("instrument-vod", "VOD", "Vodafone", "GBP", "EQUITY")
        )
        portfolioRepository.registerListing(
            Listing(
                id = "listing-lse",
                instrumentId = "instrument-vod",
                mic = "XLON",
                localSymbol = "VOD",
                tradingCurrency = "GBP",
                timezone = "Europe/London",
                calendarId = "XLON",
                status = ListingStatus.ACTIVE
            )
        )
        }
    }

    @After
    fun tearDown() {
        marketDatabase.close()
        portfolioDatabase.close()
    }

    @Test
    fun resolvesVerifiedListingFetchesRawCloseAndPersistsThroughRoom() = runBlocking {
        portfolioRepository.registerProviderMapping(
            ProviderInstrumentMapping(
                id = "mapping-eodhd-vod",
                providerId = "EODHD",
                listingId = "listing-lse",
                providerSymbol = "VOD.LSE",
                providerExchange = "LSE",
                verifiedAtEpochMillis = 1L,
                verificationMethod = "USER_REFERENCE_CHECK",
                status = ProviderMappingStatus.VERIFIED
            )
        )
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
        val useCase = EodhdMarketPriceSyncUseCase(
            portfolioRepository = portfolioRepository,
            marketPriceRepository = marketRepository,
            provider = provider,
            nowEpochMillis = { now }
        )

        val result = useCase.sync(from, to)

        assertEquals(MarketPriceSyncStatus.PERSISTED, result.status)
        assertEquals(1, result.observationCount)
        val stored = marketRepository.observationsAsOf("EODHD", now, 2 * 24 * 60 * 60 * 1000L).single()
        assertEquals("listing-lse", stored.listingId)
        assertEquals("instrument-vod", stored.instrumentId)
        assertEquals("GBP", stored.currency)
        assertEquals(java.math.BigDecimal("1.2345"), stored.price)
        assertEquals("EODHD", stored.source)
    }

    @Test
    fun refusesToFetchWhenNoVerifiedCurrentProviderMappingExists() = runBlocking {
        portfolioRepository.registerProviderMapping(
            ProviderInstrumentMapping(
                id = "mapping-eodhd-vod",
                providerId = "EODHD",
                listingId = "listing-lse",
                providerSymbol = "VOD.LSE",
                providerExchange = "LSE",
                status = ProviderMappingStatus.UNVERIFIED
            )
        )
        var requests = 0
        val provider = EodhdMarketPriceProvider(
            apiToken = "test-token",
            httpGet = { requests++; "[]" },
            nowEpochMillis = { now }
        )
        val useCase = EodhdMarketPriceSyncUseCase(
            portfolioRepository = portfolioRepository,
            marketPriceRepository = marketRepository,
            provider = provider,
            nowEpochMillis = { now }
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { useCase.sync(from, to) }
        }
        assertEquals(0, requests)
        assertEquals(emptyList<com.aportiq.core.domain.MarketPriceObservation>(),
            marketRepository.observationsAsOf("EODHD", now, 2 * 24 * 60 * 60 * 1000L))
    }
}
