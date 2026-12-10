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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MarketPriceObservationRepositoryTest {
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
    fun roundTripsExactPriceAndObservationProvenance() = runBlocking {
        val expected = observation(
            price = "123.4567890123456789",
            observedAt = 100,
            receivedAt = 105,
            basis = MarketPriceBasis.RAW
        )

        repository.save(listOf(expected))

        val actual = repository.observationsAsOf("feed-a", 105, 10).single()
        assertEquals(0, actual.price.compareTo(BigDecimal("123.4567890123456789")))
        assertEquals(expected.instrumentId, actual.instrumentId)
        assertEquals(expected.listingId, actual.listingId)
        assertEquals(expected.currency, actual.currency)
        assertEquals(expected.observedAtEpochMillis, actual.observedAtEpochMillis)
        assertEquals(expected.receivedAtEpochMillis, actual.receivedAtEpochMillis)
        assertEquals(expected.source, actual.source)
        assertEquals(expected.basis, actual.basis)
    }

    @Test
    fun asOfQueryUsesOnlyLatestRevisionAlreadyReceivedAtValuationTime() = runBlocking {
        val original = observation(price = "100", observedAt = 100, receivedAt = 105)
        val revision = observation(price = "101", observedAt = 100, receivedAt = 120)

        repository.save(listOf(original, revision))

        val beforeRevision = repository.observationsAsOf("feed-a", 110, 50).single()
        val afterRevision = repository.observationsAsOf("feed-a", 125, 50).single()

        assertEquals(0, beforeRevision.price.compareTo(BigDecimal("100")))
        assertEquals(105, beforeRevision.receivedAtEpochMillis)
        assertEquals(0, afterRevision.price.compareTo(BigDecimal("101")))
        assertEquals(120, afterRevision.receivedAtEpochMillis)
    }

    @Test
    fun replayingAnUnchangedDailyCloseWithANewReceiptTimeDoesNotCreateANewRevision() = runBlocking {
        val original = observation(
            instrumentId = "ABC",
            listingId = "listing-xnas",
            currency = "USD",
            price = "101.25",
            observedAt = 100,
            receivedAt = 105
        )
        val replay = original.copy(price = BigDecimal("101.250"), receivedAtEpochMillis = 120)

        repository.save(listOf(original))
        repository.save(listOf(replay))

        val latest = repository.observationsAsOf("feed-a", asOfEpochMillis = 125, maxAgeMillis = 50).single()
        assertEquals(BigDecimal("101.25"), latest.price)
        assertEquals(105L, latest.receivedAtEpochMillis)
    }

    @Test
    fun changedPriceForTheSameMarketSessionIsAppendedAsARevision() = runBlocking {
        val original = observation(
            instrumentId = "ABC",
            listingId = "listing-xnas",
            currency = "USD",
            price = "101.25",
            observedAt = 100,
            receivedAt = 105
        )
        val revision = original.copy(price = BigDecimal("102.10"), receivedAtEpochMillis = 120)

        repository.save(listOf(original))
        repository.save(listOf(revision))

        val beforeRevision = repository.observationsAsOf("feed-a", asOfEpochMillis = 110, maxAgeMillis = 50).single()
        val afterRevision = repository.observationsAsOf("feed-a", asOfEpochMillis = 125, maxAgeMillis = 50).single()
        assertEquals(BigDecimal("101.25"), beforeRevision.price)
        assertEquals(105L, beforeRevision.receivedAtEpochMillis)
        assertEquals(BigDecimal("102.10"), afterRevision.price)
        assertEquals(120L, afterRevision.receivedAtEpochMillis)
    }

    @Test
    fun asOfQueryExcludesFutureReceivedFutureObservedAndStalePrices() = runBlocking {
        repository.save(
            listOf(
                observation(instrumentId = "KNOWN", price = "10", observedAt = 90, receivedAt = 95),
                observation(instrumentId = "LATE", price = "20", observedAt = 90, receivedAt = 111),
                observation(instrumentId = "FUTURE", price = "30", observedAt = 111, receivedAt = 112),
                observation(instrumentId = "STALE", price = "40", observedAt = 40, receivedAt = 41)
            )
        )

        val result = repository.observationsAsOf("feed-a", asOfEpochMillis = 110, maxAgeMillis = 20)

        assertEquals(listOf("KNOWN"), result.map { it.instrumentId })
    }

    @Test
    fun queryDoesNotMixSourcesAndBasisIsPreserved() = runBlocking {
        repository.save(
            listOf(
                observation(instrumentId = "ABC", source = "feed-a", price = "10", observedAt = 100, receivedAt = 101),
                observation(instrumentId = "ABC", source = "feed-b", price = "11", observedAt = 100, receivedAt = 101,
                    basis = MarketPriceBasis.SPLIT_ADJUSTED)
            )
        )

        val result = repository.observationsAsOf("feed-a", 110, 20)

        assertEquals(1, result.size)
        assertEquals("feed-a", result.single().source)
        assertEquals(MarketPriceBasis.RAW, result.single().basis)
    }

    @Test
    fun rejectsInvalidBatchWithoutPersistingAnyObservation() = runBlocking {
        val valid = observation(instrumentId = "VALID", observedAt = 100, receivedAt = 100)
        val invalid = observation(instrumentId = "INVALID", price = "0", observedAt = 100, receivedAt = 100)

        try {
            repository.save(listOf(valid, invalid))
            throw AssertionError("Expected invalid market price to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: validate the entire batch before writing any rows.
        }

        assertTrue(repository.observationsAsOf("feed-a", 110, 20).isEmpty())
    }



    @Test
    fun migrationPreservesLegacyPricesWithoutInventingAListing() = runBlocking {
        database.close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "legacy-market-prices.db"
        context.deleteDatabase(name)
        val legacy = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        legacy.execSQL("""
            CREATE TABLE market_price_observations (
                instrumentId TEXT NOT NULL,
                currency TEXT NOT NULL,
                price TEXT NOT NULL,
                observedAtEpochMillis INTEGER NOT NULL,
                source TEXT NOT NULL,
                basis TEXT NOT NULL,
                receivedAtEpochMillis INTEGER NOT NULL,
                PRIMARY KEY(instrumentId, currency, observedAtEpochMillis, receivedAtEpochMillis, source, basis)
            )
        """.trimIndent())
        legacy.execSQL("CREATE INDEX index_market_price_observations_source_instrumentId_observedAtEpochMillis ON market_price_observations(source, instrumentId, observedAtEpochMillis)")
        legacy.execSQL("CREATE INDEX index_market_price_observations_receivedAtEpochMillis ON market_price_observations(receivedAtEpochMillis)")
        legacy.execSQL("""
            INSERT INTO market_price_observations VALUES ('ABC', 'EUR', '12.34', 100, 'feed-a', 'RAW', 105)
        """.trimIndent())
        legacy.execSQL("PRAGMA user_version = 1")
        legacy.close()

        val migrated = Room.databaseBuilder(
            context,
            MarketPriceObservationDatabase::class.java,
            name
        ).addMigrations(*MARKET_PRICE_DATABASE_MIGRATIONS).allowMainThreadQueries().build()
        try {
            val migratedRepository = MarketPriceObservationRepository(migrated.marketPriceObservationDao())
            val stored = migratedRepository.observationsAsOf("feed-a", 110, 20).single()
            assertEquals("ABC", stored.instrumentId)
            assertNull(stored.listingId)
            assertEquals(BigDecimal("12.34"), stored.price)
            assertNull("prices stored before #291 have no volume", stored.volume)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun storesAndQueriesTheSameInstrumentAcrossDifferentListingsIndependently() = runBlocking {
        val xnas = observation(
            instrumentId = "ABC", listingId = "listing-xnas",
            price = "110", observedAt = 100, receivedAt = 105
        )
        val xetr = observation(
            instrumentId = "ABC", listingId = "listing-xetr",
            price = "120", observedAt = 100, receivedAt = 105
        )

        repository.save(listOf(xnas, xetr))

        val result = repository.observationsAsOf("feed-a", 110, 20)
        assertEquals(2, result.size)
        assertEquals(
            mapOf("listing-xnas" to BigDecimal("110"), "listing-xetr" to BigDecimal("120")),
            result.associate { requireNotNull(it.listingId) to it.price }
        )
    }

    /** #291: a re-sync that brings the volume of an already stored close must keep it as a revision. */
    @Test
    fun sameCloseWithANewVolumeIsStoredAsARevisionAndAnUnchangedOneIsNot() = runBlocking {
        val withoutVolume = observation(listingId = "listing-a", observedAt = 100, receivedAt = 105)
        assertEquals(1, repository.save(listOf(withoutVolume)))
        val withVolume = withoutVolume.copy(receivedAtEpochMillis = 110, volume = BigDecimal("500"))
        assertEquals(1, repository.save(listOf(withVolume)))
        val unchangedReplay = withoutVolume.copy(receivedAtEpochMillis = 120, volume = BigDecimal("500.0"))
        assertEquals(0, repository.save(listOf(unchangedReplay)))

        val latest = repository.observationsAsOf("feed-a", 130, 100).single()
        assertEquals(0, BigDecimal("500").compareTo(latest.volume))
        assertEquals(110L, latest.receivedAtEpochMillis)
    }

    @Test
    fun historyReturnsEveryRevisionOfOneListingInTheWindowKnownAtTheInstant() = runBlocking {
        repository.save(listOf(
            observation(listingId = "listing-a", observedAt = 100, receivedAt = 101, volume = "10"),
            observation(listingId = "listing-a", observedAt = 200, receivedAt = 201, volume = "20"),
            observation(listingId = "listing-a", observedAt = 200, receivedAt = 400, price = "13", volume = "20"),
            observation(listingId = "listing-a", observedAt = 50, receivedAt = 51, volume = "5"),
            observation(listingId = "listing-b", observedAt = 200, receivedAt = 201, volume = "99")
        ))

        val history = repository.historyAsOf(
            "feed-a", "ABC", "listing-a", "EUR", fromObservedAtEpochMillis = 100, asOfEpochMillis = 300
        )

        val revisions = history.map { it.observedAtEpochMillis to it.receivedAtEpochMillis }
        assertEquals(listOf(100L to 101L, 200L to 201L), revisions)
    }

    private fun observation(
        instrumentId: String = "ABC",
        listingId: String? = null,
        currency: String = "EUR",
        price: String = "12.34",
        observedAt: Long,
        receivedAt: Long,
        source: String = "feed-a",
        basis: MarketPriceBasis = MarketPriceBasis.RAW,
        volume: String? = null
    ) = MarketPriceObservation(
        instrumentId = instrumentId,
        listingId = listingId,
        currency = currency,
        price = BigDecimal(price),
        observedAtEpochMillis = observedAt,
        source = source,
        basis = basis,
        receivedAtEpochMillis = receivedAt,
        volume = volume?.let(::BigDecimal)
    )
}
