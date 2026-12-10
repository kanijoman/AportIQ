package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.FxRateType
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FxObservationRepositoryTest {
    private lateinit var database: FxObservationDatabase
    private lateinit var repository: FxObservationRepository

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            FxObservationDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = FxObservationRepository(database.fxObservationDao())
    }

    @After fun tearDown() {
        database.close()
    }

    private fun observation(
        rate: String,
        observedAt: Long,
        receivedAt: Long = observedAt,
        source: String = "ecb",
        type: FxRateType = FxRateType.REFERENCE
    ) = FxObservation(
        baseCurrency = "USD",
        quoteCurrency = "EUR",
        rate = BigDecimal(rate),
        observedAtEpochMillis = observedAt,
        source = source,
        rateType = type,
        receivedAtEpochMillis = receivedAt
    )

    @Test fun persistsExactDecimalAndAllProvenanceFields() = runBlocking {
        repository.save(listOf(observation("0.923456789012345678", 100, 105)))
        val loaded = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 110, 20).single()

        assertEquals(0, loaded.rate.compareTo(BigDecimal("0.923456789012345678")))
        assertEquals(100L, loaded.observedAtEpochMillis)
        assertEquals(105L, loaded.receivedAtEpochMillis)
        assertEquals("ecb", loaded.source)
        assertEquals(FxRateType.REFERENCE, loaded.rateType)
    }

    @Test fun keepsProviderRevisionsAndSelectsOnlyTheLatestRevisionKnownAtAsOf() = runBlocking {
        repository.save(listOf(
            observation("0.90", 100, 110),
            observation("0.91", 100, 130)
        ))

        val beforeCorrectionWasReceived =
            repository.observationsAsOf("ecb", FxRateType.REFERENCE, 120, 50).single()
        val afterCorrectionWasReceived =
            repository.observationsAsOf("ecb", FxRateType.REFERENCE, 140, 50).single()

        assertEquals(0, beforeCorrectionWasReceived.rate.compareTo(BigDecimal("0.90")))
        assertEquals(0, afterCorrectionWasReceived.rate.compareTo(BigDecimal("0.91")))
        assertEquals(2, database.fxObservationDao().count())
    }

    @Test fun isolatesProviderAndRateTypeAndExcludesFutureOrStaleRows() = runBlocking {
        repository.save(listOf(
            observation("0.90", 100, 105, source = "ecb"),
            observation("0.91", 100, 105, source = "other"),
            observation("0.92", 100, 105, type = FxRateType.MID),
            observation("0.93", 200, 205),
            observation("0.94", 100, 150)
        ))

        val result = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 120, 30)
        assertEquals(1, result.size)
        assertEquals(0, result.single().rate.compareTo(BigDecimal("0.90")))

        val beforeLateArrival = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 104, 100)
        assertTrue(beforeLateArrival.isEmpty())
        val stale = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 140, 20)
        assertTrue(stale.isEmpty())
    }

    @Test fun historicalCaptureQueryRetainsEarlierRevisionsForTransactionTimestampSelection() = runBlocking {
        repository.save(listOf(
            observation("0.90", 100, 110),
            observation("0.91", 100, 130),
            observation("0.92", 150, 151)
        ))

        val allKnownAtCapture = repository.observationsReceivedBy(140L)

        assertEquals(2, allKnownAtCapture.size)
        assertEquals(
            0,
            allKnownAtCapture.single { it.receivedAtEpochMillis <= 120L }.rate.compareTo(BigDecimal("0.90"))
        )
        assertTrue(allKnownAtCapture.none { it.receivedAtEpochMillis > 140L })
    }

    @Test fun invalidObservationsAreRejectedBeforeAnyWrite() = runBlocking {
        try {
            repository.save(listOf(observation("0", 100)))
            throw AssertionError("Expected non-positive FX rate rejection")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            repository.save(listOf(observation("0.9", 100, 99)))
            throw AssertionError("Expected received timestamp validation")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        assertFalse(database.fxObservationDao().count() > 0)
    }

    @Test fun savingAnIdenticalObservationTwiceIsIdempotent() = runBlocking {
        val observation = observation("0.91", 100, 110)
        repository.save(listOf(observation))
        repository.save(listOf(observation))

        assertEquals(1, database.fxObservationDao().count())
        val loaded = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 120, 50).single()
        assertEquals(0, loaded.rate.compareTo(BigDecimal("0.91")))
    }

    @Test fun redownloadingAnUnchangedRateDoesNotAddARevisionButACorrectionDoesRegression() = runBlocking {
        repository.save(listOf(observation("0.91", 100, 110)))
        repository.save(listOf(observation("0.91", 100, 210)))
        repository.save(listOf(observation("0.91", 100, 310)))
        assertEquals(1, database.fxObservationDao().count())

        repository.save(listOf(observation("0.92", 100, 410)))
        repository.save(listOf(observation("0.92", 100, 510)))

        assertEquals(2, database.fxObservationDao().count())
        assertEquals(0, repository.observationsAsOf("ecb", FxRateType.REFERENCE, 450, 400).single().rate
            .compareTo(BigDecimal("0.92")))
    }

    @Test fun conflictingPayloadForTheSameObservationIdentityIsRejectedWithoutReplacingStoredRate() = runBlocking {
        repository.save(listOf(observation("0.91", 100, 110)))
        try {
            repository.save(listOf(observation("0.92", 100, 110)))
            throw AssertionError("Expected conflicting FX observation identity to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: the same observation identity cannot silently revise its payload.
        }

        val loaded = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 120, 50).single()
        assertEquals(0, loaded.rate.compareTo(BigDecimal("0.91")))
        assertEquals(1, database.fxObservationDao().count())
    }


    @Test fun asOfAndFreshnessBoundariesAreInclusiveWithoutAdmittingFutureReceipt() = runBlocking {
        repository.save(listOf(
            observation("0.90", 100, 110),
            observation("0.91", 110, 110)
        ))

        val exactlyAtReceipt = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 110, 10)
        assertEquals(2, exactlyAtReceipt.size)

        val beforeReceipt = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 109, 10)
        assertTrue(beforeReceipt.isEmpty())

        val exactlyAtFreshnessCutoff =
            repository.observationsAsOf("ecb", FxRateType.REFERENCE, 120, 20)
        assertEquals(2, exactlyAtFreshnessCutoff.size)

        val justBeyondFreshnessCutoff =
            repository.observationsAsOf("ecb", FxRateType.REFERENCE, 120, 19)
        assertEquals(1, justBeyondFreshnessCutoff.size)
        assertEquals(0, justBeyondFreshnessCutoff.single().rate.compareTo(BigDecimal("0.91")))
    }

    @Test fun zeroMaximumAgeAllowsOnlyAnObservationKnownAtTheExactValuationInstant() = runBlocking {
        repository.save(listOf(
            observation("0.90", 100, 100),
            observation("0.91", 100, 101)
        ))

        val result = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 100, 0)

        assertEquals(1, result.size)
        assertEquals(0, result.single().rate.compareTo(BigDecimal("0.90")))
    }

    @Test fun conflictingObservationRollsBackEarlierInsertsFromTheSameBatch() = runBlocking {
        repository.save(listOf(observation("0.90", 100, 110)))

        try {
            repository.save(listOf(
                observation("0.92", 200, 210),
                observation("0.91", 100, 110)
            ))
            throw AssertionError("Expected conflicting identity to abort the batch")
        } catch (_: IllegalArgumentException) {
            // Expected: the Room transaction must roll back the preceding insert.
        }

        assertEquals(1, database.fxObservationDao().count())
        val stored = repository.observationsAsOf("ecb", FxRateType.REFERENCE, 220, 200)
        assertEquals(1, stored.size)
        assertEquals(0, stored.single().rate.compareTo(BigDecimal("0.90")))
    }

    @Test fun retrievesEligibleCandidatesAcrossProvidersAndRateTypesForPolicySelection() = runBlocking {
        repository.save(listOf(
            observation("0.90", 100, 105, source = "ecb", type = FxRateType.REFERENCE),
            observation("0.91", 100, 106, source = "frankfurter", type = FxRateType.REFERENCE),
            observation("0.92", 100, 107, source = "broker", type = FxRateType.EXECUTION),
            observation("0.93", 100, 108, source = "broker", type = FxRateType.BID),
            observation("0.94", 200, 205, source = "future-market"),
            observation("0.95", 100, 130, source = "late-arrival")
        ))

        val candidates = repository.observationsAsOf(asOfEpochMillis = 120, maxAgeMillis = 20)

        assertEquals(setOf("ecb", "frankfurter", "broker"), candidates.map { it.source }.toSet())
        assertEquals(
            setOf(FxRateType.REFERENCE, FxRateType.EXECUTION, FxRateType.BID),
            candidates.map { it.rateType }.toSet()
        )
        assertTrue(candidates.none { it.source == "future-market" || it.source == "late-arrival" })
    }

    @Test fun crossProviderQueryKeepsLatestKnownRevisionPerSourceAndTypeWithoutHidingOtherCandidates() = runBlocking {
        repository.save(listOf(
            observation("0.90", 100, 105, source = "ecb", type = FxRateType.REFERENCE),
            observation("0.91", 100, 115, source = "ecb", type = FxRateType.REFERENCE),
            observation("0.92", 100, 110, source = "frankfurter", type = FxRateType.REFERENCE),
            observation("1.10", 100, 112, source = "broker", type = FxRateType.EXECUTION)
        ))

        val beforeEcbCorrection = repository.observationsAsOf(110, 20)
        val afterEcbCorrection = repository.observationsAsOf(120, 20)

        // At t=110 the ECB original and Frankfurter candidate are known;
        // the ECB correction (t=115) and broker execution rate (t=112) are not.
        assertEquals(2, beforeEcbCorrection.size)
        assertEquals(setOf("ecb", "frankfurter"), beforeEcbCorrection.map { it.source }.toSet())
        assertEquals(0, beforeEcbCorrection.single { it.source == "ecb" }.rate.compareTo(BigDecimal("0.90")))
        assertEquals(3, afterEcbCorrection.size)
        assertEquals(0, afterEcbCorrection.single { it.source == "ecb" }.rate.compareTo(BigDecimal("0.91")))
        assertEquals(0, afterEcbCorrection.single { it.source == "frankfurter" }.rate.compareTo(BigDecimal("0.92")))
        assertEquals(0, afterEcbCorrection.single { it.rateType == FxRateType.EXECUTION }.rate.compareTo(BigDecimal("1.10")))
    }

    @Test fun crossProviderQueryAppliesFreshnessAndReceiptBoundariesInclusively() = runBlocking {
        repository.save(listOf(
            observation("0.90", 100, 110, source = "received-at-boundary"),
            observation("0.91", 100, 111, source = "received-after-boundary"),
            observation("0.92", 90, 110, source = "freshness-boundary"),
            observation("0.93", 89, 110, source = "stale")
        ))

        val result = repository.observationsAsOf(asOfEpochMillis = 110, maxAgeMillis = 20)

        assertEquals(setOf("received-at-boundary", "freshness-boundary"), result.map { it.source }.toSet())
    }
}
