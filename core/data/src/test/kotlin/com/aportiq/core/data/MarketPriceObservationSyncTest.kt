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

@RunWith(RobolectricTestRunner::class)
class MarketPriceObservationSyncTest {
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
    fun syncPersistsProviderObservationsWithoutChangingTheirProvenance() = runBlocking {
        val expected = observation(
            instrumentId = "ABC",
            source = "provider-a",
            observedAt = 100,
            receivedAt = 110,
            basis = MarketPriceBasis.SPLIT_ADJUSTED
        )
        val sync = syncWith(providerResult = listOf(expected))

        val result = sync.sync(setOf(target()), fromEpochMillis = 90, toEpochMillis = 105)

        assertEquals(MarketPriceSyncStatus.PERSISTED, result.status)
        assertEquals(1, result.observationCount)
        val stored = repository.observationsAsOf("provider-a", 110, 20).single()
        assertEquals(expected, stored)
    }

    @Test
    fun emptyProviderResponseIsReportedAsEmptyAndDoesNotWrite() = runBlocking {
        val sync = syncWith(providerResult = emptyList())

        val result = sync.sync(setOf(target()), fromEpochMillis = 90, toEpochMillis = 105)

        assertEquals(MarketPriceSyncStatus.EMPTY, result.status)
        assertEquals(0, result.observationCount)
        assertTrue(repository.observationsAsOf("provider-a", 200, 200).isEmpty())
    }

    @Test
    fun retryableProviderFailureIsRetriedAndThenPersisted() = runBlocking {
        var attempts = 0
        val expected = observation(source = "provider-a", observedAt = 100, receivedAt = 110)
        val provider = object : MarketPriceDataProvider {
            override val sourceId = "provider-a"
            override suspend fun fetch(request: MarketPriceSyncRequest): List<MarketPriceObservation> {
                attempts++
                if (attempts == 1) throw MarketPriceProviderException("temporary outage", retryable = true)
                return listOf(expected)
            }
        }
        var waits = 0
        val sync = MarketPriceObservationSync(
            provider = provider,
            repository = repository,
            nowEpochMillis = { 120 },
            maxAttempts = 3,
            waitBeforeRetry = { waits++ }
        )

        val result = sync.sync(setOf(target()), fromEpochMillis = 90, toEpochMillis = 105)

        assertEquals(MarketPriceSyncStatus.PERSISTED, result.status)
        assertEquals(2, attempts)
        assertEquals(1, waits)
        assertEquals(1, repository.observationsAsOf("provider-a", 120, 30).size)
    }

    @Test
    fun nonRetryableProviderFailureIsPropagatedWithoutRetry() = runBlocking {
        var attempts = 0
        val provider = object : MarketPriceDataProvider {
            override val sourceId = "provider-a"
            override suspend fun fetch(request: MarketPriceSyncRequest): List<MarketPriceObservation> {
                attempts++
                throw MarketPriceProviderException("invalid mapping", retryable = false)
            }
        }
        val sync = MarketPriceObservationSync(
            provider = provider,
            repository = repository,
            nowEpochMillis = { 120 },
            maxAttempts = 3,
            waitBeforeRetry = {}
        )

        assertThrows(MarketPriceProviderException::class.java) {
            runBlocking { sync.sync(setOf(target()), 90, 105) }
        }
        assertEquals(1, attempts)
        assertTrue(repository.observationsAsOf("provider-a", 120, 30).isEmpty())
    }

    @Test
    fun laterRevisionIsStoredAndRemainsPointInTimeQueryable() = runBlocking {
        val first = observation(price = "100", observedAt = 100, receivedAt = 105)
        val revision = observation(price = "101", observedAt = 100, receivedAt = 120)
        val sync = syncWith(providerResult = listOf(first, revision))

        sync.sync(setOf(target()), fromEpochMillis = 90, toEpochMillis = 105)

        assertEquals(BigDecimal("100"), repository.observationsAsOf("provider-a", 110, 50).single().price)
        assertEquals(BigDecimal("101"), repository.observationsAsOf("provider-a", 125, 50).single().price)
    }

    @Test
    fun invalidProviderBatchIsRejectedBeforeAnyObservationIsPersisted() = runBlocking {
        val valid = observation(instrumentId = "ABC", observedAt = 100, receivedAt = 110)
        val outsideRequest = observation(instrumentId = "OTHER", observedAt = 100, receivedAt = 110)
        val sync = syncWith(providerResult = listOf(valid, outsideRequest))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { sync.sync(setOf(target()), 90, 105) }
        }
        assertTrue(repository.observationsAsOf("provider-a", 120, 30).isEmpty())
    }

    @Test
    fun repeatedIdenticalProviderBatchIsIdempotent() = runBlocking {
        val expected = observation(source = "provider-a", observedAt = 100, receivedAt = 110)
        val sync = syncWith(providerResult = listOf(expected))

        sync.sync(setOf(target()), 90, 105)
        sync.sync(setOf(target()), 90, 105)

        assertEquals(1, repository.observationsAsOf("provider-a", 120, 30).size)
    }

    @Test
    fun syncReportsOnlyNewlyPersistedRowsWhenAnUnchangedCloseIsFetchedAgain() = runBlocking {
        var receivedAt = 110L
        val provider = object : MarketPriceDataProvider {
            override val sourceId = "provider-a"
            override suspend fun fetch(request: MarketPriceSyncRequest): List<MarketPriceObservation> =
                listOf(observation(observedAt = 100, receivedAt = receivedAt++))
        }
        val sync = MarketPriceObservationSync(
            provider = provider,
            repository = repository,
            nowEpochMillis = { 120 },
            maxAttempts = 1
        )

        val first = sync.sync(setOf(target()), 90, 105)
        val replay = sync.sync(setOf(target()), 90, 105)

        assertEquals(1, first.observationCount)
        assertEquals(0, replay.observationCount)
        assertEquals(MarketPriceSyncStatus.PERSISTED, replay.status)
        assertEquals(1, repository.observationsAsOf("provider-a", 120, 30).size)
    }

    @Test
    fun conflictingPayloadForSameObservationIdentityIsRejected() = runBlocking {
        val original = observation(price = "100", observedAt = 100, receivedAt = 110)
        val conflicting = observation(price = "101", observedAt = 100, receivedAt = 110)

        repository.save(listOf(original))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.save(listOf(conflicting)) }
        }

        assertEquals(original, repository.observationsAsOf("provider-a", 120, 30).single())
    }

    @Test
    fun retryableProviderFailureStopsAtConfiguredMaximumAttempts() = runBlocking {
        var attempts = 0
        var waits = 0
        val provider = object : MarketPriceDataProvider {
            override val sourceId = "provider-a"
            override suspend fun fetch(request: MarketPriceSyncRequest): List<MarketPriceObservation> {
                attempts++
                throw MarketPriceProviderException("temporary outage", retryable = true)
            }
        }
        val sync = MarketPriceObservationSync(
            provider = provider,
            repository = repository,
            nowEpochMillis = { 120 },
            maxAttempts = 3,
            waitBeforeRetry = { waits++ }
        )

        assertThrows(MarketPriceProviderException::class.java) {
            runBlocking { sync.sync(setOf(target()), 90, 105) }
        }
        assertEquals(3, attempts)
        assertEquals(2, waits)
        assertTrue(repository.observationsAsOf("provider-a", 120, 30).isEmpty())
    }

    @Test
    fun rejectsFutureMarketObservationBeforePersistingBatch() = runBlocking {
        val future = observation(observedAt = 130, receivedAt = 135)
        val sync = syncWith(providerResult = listOf(future))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { sync.sync(setOf(target()), 90, 140) }
        }
        assertTrue(repository.observationsAsOf("provider-a", 140, 100).isEmpty())
    }

    @Test
    fun rejectsObservationFromDifferentProviderBeforePersistingBatch() = runBlocking {
        val foreign = observation(source = "provider-b", observedAt = 100, receivedAt = 110)
        val sync = syncWith(providerResult = listOf(foreign))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { sync.sync(setOf(target()), 90, 105) }
        }
        assertTrue(repository.observationsAsOf("provider-a", 120, 30).isEmpty())
        assertTrue(repository.observationsAsOf("provider-b", 120, 30).isEmpty())
    }

    private fun target() = MarketPriceSyncTarget(
        listingId = "listing-a",
        instrumentId = "ABC",
        tradingCurrency = "EUR",
        providerId = "provider-a",
        providerSymbol = "ABC.EU",
        providerExchange = "XEUR",
        mic = "XEUR"
    )

    private fun syncWith(
        providerResult: List<MarketPriceObservation>
    ): MarketPriceObservationSync {
        val provider = object : MarketPriceDataProvider {
            override val sourceId = "provider-a"
            override suspend fun fetch(request: MarketPriceSyncRequest) = providerResult
        }
        return MarketPriceObservationSync(
            provider = provider,
            repository = repository,
            nowEpochMillis = { 120 },
            maxAttempts = 1,
            waitBeforeRetry = {}
        )
    }

    private fun observation(
        instrumentId: String = "ABC",
        currency: String = "EUR",
        price: String = "12.34",
        observedAt: Long,
        receivedAt: Long,
        source: String = "provider-a",
        basis: MarketPriceBasis = MarketPriceBasis.RAW
    ) = MarketPriceObservation(
        instrumentId = instrumentId,
        currency = currency,
        price = BigDecimal(price),
        observedAtEpochMillis = observedAt,
        source = source,
        basis = basis,
        receivedAtEpochMillis = receivedAt,
        listingId = "listing-a"
    )
}
