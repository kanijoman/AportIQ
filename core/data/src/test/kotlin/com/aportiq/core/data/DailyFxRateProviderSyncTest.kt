package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.FxRateType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DailyFxRateProviderSyncTest {
    private lateinit var database: FxObservationDatabase
    private lateinit var repository: FxObservationRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            FxObservationDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = FxObservationRepository(database.fxObservationDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun syncPersistsTheFallbackSnapshotAndRetainsItsProviderProvenance() = runBlocking {
        val receivedAt = Instant.parse("2024-01-05T10:00:00Z").toEpochMilli()
        val fallbackObservation = FxObservation(
            baseCurrency = "EUR",
            quoteCurrency = "USD",
            rate = BigDecimal("1.0912"),
            observedAtEpochMillis = Instant.parse("2024-01-04T00:00:00Z").toEpochMilli(),
            source = FrankfurterFxProvider.SOURCE_ID,
            rateType = FxRateType.REFERENCE,
            receivedAtEpochMillis = receivedAt
        )
        val primary = StubDailyProvider(emptyList())
        val fallback = StubDailyProvider(listOf(fallbackObservation))
        val sync = EcbFxSync(FallbackFxRateProvider(primary, fallback), repository)

        val count = sync.sync(
            setOf("USD"),
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-05")
        )

        assertEquals(1, count)
        assertEquals(1, primary.calls)
        assertEquals(1, fallback.calls)
        val stored = repository.observationsAsOf(
            FrankfurterFxProvider.SOURCE_ID,
            FxRateType.REFERENCE,
            receivedAt,
            10 * 24 * 60 * 60 * 1000L
        )
        assertEquals(listOf(fallbackObservation), stored)
        assertEquals(1, database.fxObservationDao().count())
    }

    private class StubDailyProvider(
        private val observations: List<FxObservation>
    ) : DailyFxRateProvider {
        var calls = 0

        override suspend fun fetchDailyReferenceRates(
            currencies: Set<String>,
            startDate: LocalDate,
            endDate: LocalDate
        ): List<FxObservation> {
            calls++
            return observations
        }
    }

    @Test
    fun syncRejectsFrankfurterObservationOutsideRequestedWindowBeforePersistingAnyRows() = runBlocking {
        val receivedAt = Instant.parse("2024-01-05T10:00:00Z").toEpochMilli()
        val csv = listOf(
            "date,base,quote,rate",
            "2024-01-02,EUR,USD,1.0912",
            "2024-01-05,EUR,GBP,0.8621"
        ).joinToString("\n")
        val provider = FrankfurterFxProvider(
            transport = FrankfurterFxTransport { csv },
            nowEpochMillis = { receivedAt }
        )
        val sync = EcbFxSync(provider, repository)

        try {
            sync.sync(
                setOf("USD", "GBP"),
                LocalDate.parse("2024-01-02"),
                LocalDate.parse("2024-01-04")
            )
            throw AssertionError("Expected out-of-window Frankfurter observation to fail")
        } catch (_: FrankfurterFxProviderException) {
            // The whole provider response is rejected before repository persistence.
        }

        assertEquals(0, database.fxObservationDao().count())
    }

}
