package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.FxRateType
import java.time.Instant
import java.time.LocalDate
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
class EcbFxSyncTest {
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

    private val header =
        "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE"

    private val receivedAt =
        Instant.parse("2024-01-05T10:00:00Z").toEpochMilli()

    private fun syncFor(csv: String, receivedAtMillis: Long = receivedAt): EcbFxSync {
        val provider = EcbFxProvider(
            transport = EcbFxTransport { csv },
            nowEpochMillis = { receivedAtMillis }
        )
        return EcbFxSync(provider, repository)
    }

    @Test
    fun syncPersistsNormalizedProviderObservationsAndReturnsCount() = runBlocking {
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-02,1.0912",
            "D,GBP,EUR,SP00,A,2024-01-02,0.8621"
        ).joinToString("\n")

        val count = syncFor(csv).sync(
            setOf("USD", "GBP"),
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-05")
        )

        assertEquals(2, count)
        val stored = repository.observationsAsOf(
            EcbFxProvider.SOURCE_ID,
            FxRateType.REFERENCE,
            receivedAt,
            10 * 24 * 60 * 60 * 1000L
        )
        assertEquals(2, stored.size)
        assertTrue(stored.all { it.baseCurrency == "EUR" })
        assertEquals("0.8621", stored.single { it.quoteCurrency == "GBP" }.rate.toPlainString())
        assertEquals("1.0912", stored.single { it.quoteCurrency == "USD" }.rate.toPlainString())
        assertTrue(stored.all { it.receivedAtEpochMillis == receivedAt })
        assertEquals(2, database.fxObservationDao().count())
    }

    @Test
    fun providerFailureDoesNotPersistEarlierRowsFromTheSameResponse() = runBlocking {
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-02,1.0912",
            "D,GBP,EUR,SP00,A,2024-01-02,not-a-rate"
        ).joinToString("\n")

        try {
            syncFor(csv).sync(
                setOf("USD", "GBP"),
                LocalDate.parse("2024-01-01"),
                LocalDate.parse("2024-01-05")
            )
            throw AssertionError("Expected malformed provider response to fail")
        } catch (_: EcbFxProviderException) {
            // Expected: the provider must finish parsing before the repository is called.
        }

        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun transportFailureDoesNotWriteObservations() = runBlocking {
        val provider = EcbFxProvider(
            transport = EcbFxTransport { throw EcbFxProviderException("ECB unavailable") },
            nowEpochMillis = { receivedAt }
        )
        val sync = EcbFxSync(provider, repository)

        try {
            sync.sync(
                setOf("USD"),
                LocalDate.parse("2024-01-01"),
                LocalDate.parse("2024-01-05")
            )
            throw AssertionError("Expected transport failure to propagate")
        } catch (error: EcbFxProviderException) {
            assertEquals("ECB unavailable", error.message)
        }

        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun emptyProviderSnapshotReturnsZeroAndLeavesStoreUnchanged() = runBlocking {
        val count = syncFor(header).sync(
            setOf("USD"),
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-05")
        )

        assertEquals(0, count)
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun repeatedSyncsPersistRevisionsWithTheirActualReceiptTimes() = runBlocking {
        val firstReceivedAt = Instant.parse("2024-01-05T10:00:00Z").toEpochMilli()
        val secondReceivedAt = Instant.parse("2024-01-06T10:00:00Z").toEpochMilli()
        val firstCsv = listOf(header, "D,USD,EUR,SP00,A,2024-01-02,1.0912").joinToString("\n")
        val revisedCsv = firstCsv.replace("1.0912", "1.0913")

        assertEquals(
            1,
            syncFor(firstCsv, firstReceivedAt).sync(
                setOf("USD"), LocalDate.parse("2024-01-02"), LocalDate.parse("2024-01-02")
            )
        )
        assertEquals(
            1,
            syncFor(revisedCsv, secondReceivedAt).sync(
                setOf("USD"), LocalDate.parse("2024-01-02"), LocalDate.parse("2024-01-02")
            )
        )

        val beforeRevision = repository.observationsAsOf(
            EcbFxProvider.SOURCE_ID, FxRateType.REFERENCE, firstReceivedAt, 10 * 24 * 60 * 60 * 1000L
        ).single()
        val afterRevision = repository.observationsAsOf(
            EcbFxProvider.SOURCE_ID, FxRateType.REFERENCE, secondReceivedAt, 10 * 24 * 60 * 60 * 1000L
        ).single()

        assertEquals("1.0912", beforeRevision.rate.toPlainString())
        assertEquals(firstReceivedAt, beforeRevision.receivedAtEpochMillis)
        assertEquals("1.0913", afterRevision.rate.toPlainString())
        assertEquals(secondReceivedAt, afterRevision.receivedAtEpochMillis)
        assertEquals(2, database.fxObservationDao().count())
    }


    @Test
    fun rejectsRowsWithUnexpectedEcbSeriesDimensions() = runBlocking {
        val csv = listOf(header, "M,USD,EUR,SP00,A,2024-01-02,1.0912").joinToString("\n")
        assertThrows(EcbFxProviderException::class.java) {
            runBlocking { syncFor(csv).sync(setOf("USD"), LocalDate.parse("2024-01-01"), LocalDate.parse("2024-01-05")) }
        }
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun rejectsUnrequestedCurrencyInProviderResponse() = runBlocking {
        val csv = listOf(header, "D,JPY,EUR,SP00,A,2024-01-02,158.12").joinToString("\n")
        assertThrows(EcbFxProviderException::class.java) {
            runBlocking { syncFor(csv).sync(setOf("USD"), LocalDate.parse("2024-01-01"), LocalDate.parse("2024-01-05")) }
        }
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun rejectsInvalidObservationDateBeforePersistingAnyRows() = runBlocking {
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-02,1.0912",
            "D,GBP,EUR,SP00,A,not-a-date,0.8621"
        ).joinToString("\n")
        assertThrows(EcbFxProviderException::class.java) {
            runBlocking { syncFor(csv).sync(setOf("USD", "GBP"), LocalDate.parse("2024-01-01"), LocalDate.parse("2024-01-05")) }
        }
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun identicalDuplicateRowsInOneSnapshotAreDeduplicated() = runBlocking {
        val row = "D,USD,EUR,SP00,A,2024-01-02,1.0912"
        val csv = listOf(header, row, row).joinToString("\n")
        val count = syncFor(csv).sync(setOf("USD"), LocalDate.parse("2024-01-01"), LocalDate.parse("2024-01-05"))
        assertEquals(1, count)
        assertEquals(1, database.fxObservationDao().count())
    }

    @Test
    fun conflictingDuplicateRowsWithSameObservationIdentityAreRejected() = runBlocking {
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-02,1.0912",
            "D,USD,EUR,SP00,A,2024-01-02,1.0913"
        ).joinToString("\n")
        assertThrows(EcbFxProviderException::class.java) {
            runBlocking { syncFor(csv).sync(setOf("USD"), LocalDate.parse("2024-01-01"), LocalDate.parse("2024-01-05")) }
        }
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun skipsRowsWithoutAnObservationValue() = runBlocking {
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-02,",
            "D,GBP,EUR,SP00,A,2024-01-02,0.8621"
        ).joinToString("\n")

        val count = syncFor(csv).sync(
            setOf("USD", "GBP"),
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-05")
        )

        assertEquals(1, count)
        assertEquals(1, database.fxObservationDao().count())
        assertEquals("GBP", repository.observationsAsOf(
            EcbFxProvider.SOURCE_ID,
            FxRateType.REFERENCE,
            receivedAt,
            10 * 24 * 60 * 60 * 1000L
        ).single().quoteCurrency)
    }

    @Test
    fun rejectsUnterminatedQuotedCsvFieldBeforePersistingAnyRows() = runBlocking {
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-02,1.0912",
            "D,GBP,EUR,SP00,A,2024-01-02,\"0.8621"
        ).joinToString("\n")

        assertThrows(EcbFxProviderException::class.java) {
            runBlocking {
                syncFor(csv).sync(
                    setOf("USD", "GBP"),
                    LocalDate.parse("2024-01-01"),
                    LocalDate.parse("2024-01-05")
                )
            }
        }
        assertEquals(0, database.fxObservationDao().count())
    }


    @Test
    fun rejectsEcbObservationsOutsideRequestedDateWindowBeforePersistingAnyRows() = runBlocking {
        val start = LocalDate.parse("2024-01-02")
        val end = LocalDate.parse("2024-01-04")
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-02,1.0912",
            "D,GBP,EUR,SP00,A,2024-01-05,0.8621"
        ).joinToString("\\n")

        assertThrows(EcbFxProviderException::class.java) {
            runBlocking { syncFor(csv).sync(setOf("USD", "GBP"), start, end) }
        }
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun rejectsEcbObservationBeforeRequestedStartDateBeforePersistingAnyRows() = runBlocking {
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-01,1.0912"
        ).joinToString("\\n")

        assertThrows(EcbFxProviderException::class.java) {
            runBlocking {
                syncFor(csv).sync(
                    setOf("USD"),
                    LocalDate.parse("2024-01-02"),
                    LocalDate.parse("2024-01-04")
                )
            }
        }
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun acceptsEcbObservationsOnBothRequestedDateWindowBoundaries() = runBlocking {
        val csv = listOf(
            header,
            "D,USD,EUR,SP00,A,2024-01-02,1.0912",
            "D,GBP,EUR,SP00,A,2024-01-04,0.8621"
        ).joinToString("\\n")

        val count = syncFor(csv).sync(
            setOf("USD", "GBP"),
            LocalDate.parse("2024-01-02"),
            LocalDate.parse("2024-01-04")
        )

        assertEquals(2, count)
        assertEquals(2, database.fxObservationDao().count())
    }

}
