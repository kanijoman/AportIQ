package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.aportiq.core.data.DailyFxRateProvider
import com.aportiq.core.data.EcbFxProvider
import com.aportiq.core.data.EcbFxProviderException
import com.aportiq.core.data.FrankfurterFxProvider
import com.aportiq.core.data.FrankfurterFxProviderException
import com.aportiq.core.data.EcbFxSync
import com.aportiq.core.data.EcbFxTransport
import com.aportiq.core.data.FallbackFxRateProvider
import com.aportiq.core.data.FxObservationDatabase
import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.FxRateType
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class EcbFxSyncWorkerTest {
    private lateinit var context: Context
    private lateinit var database: FxObservationDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(
            context,
            FxObservationDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun worker(transport: EcbFxTransport): EcbFxSyncWorker {
        val worker = TestListenableWorkerBuilder<EcbFxSyncWorker>(context).build()
        worker.now = { Instant.parse("2026-12-05T23:30:00Z") }
        worker.earliestEventProvider = { null }
        worker.syncFactory = {
            EcbFxSync(
                EcbFxProvider(transport) { Instant.parse("2026-12-05T23:31:00Z").toEpochMilli() },
                FxObservationRepository(database.fxObservationDao())
            )
        }
        return worker
    }

    @Test
    fun successfulWorkPersistsRatesAndReportsTheUtcWindow() = runBlocking {
        val csv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,USD,EUR,SP00,A,2026-12-04,1.1712",
            "D,GBP,EUR,SP00,A,2026-12-04,0.8721"
        ).joinToString("\n")

        val result = worker(EcbFxTransport { csv }).doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals(2, database.fxObservationDao().count())
        assertEquals(2, (result as ListenableWorker.Result.Success).outputData.getInt("observations_saved", -1))
        assertEquals("2026-11-28", result.outputData.getString("window_start"))
        assertEquals("2026-12-05", result.outputData.getString("window_end"))
    }

    @Test
    fun workBackfillsTheWindowFromTheEarliestLedgerEventRegression() = runBlocking {
        val csv = "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE"
        val worker = worker(EcbFxTransport { csv })
        worker.earliestEventProvider = { Instant.parse("2026-10-15T09:00:00Z") }

        val result = worker.doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals("2026-10-08", (result as ListenableWorker.Result.Success).outputData.getString("window_start"))
    }

    @Test
    fun transientTransportFailureRequestsWorkManagerRetry() = runBlocking {
        val result = worker(EcbFxTransport {
            throw EcbFxProviderException("ECB temporarily unavailable", retryable = true)
        }).doWork()

        assertTrue(result is ListenableWorker.Result.Retry)
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun invalidProviderPayloadFailsWithoutRetryOrPartialPersistence() = runBlocking {
        val csv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,USD,EUR,SP00,A,2026-12-04,1.1712",
            "D,GBP,EUR,SP00,A,2026-12-04,not-a-rate"
        ).joinToString("\n")

        val result = worker(EcbFxTransport { csv }).doWork()

        assertTrue(result is ListenableWorker.Result.Failure)
        assertEquals("EcbFxProviderException", result.outputData.getString("error_type"))
        assertEquals(0, database.fxObservationDao().count())
    }

    @Test
    fun retriesTransientFrankfurterAndIoFailuresButNotPermanentFailures() {
        assertTrue(EcbFxWorkPolicy.shouldRetry(FrankfurterFxProviderException("Frankfurter unavailable", retryable = true)))
        assertFalse(EcbFxWorkPolicy.shouldRetry(FrankfurterFxProviderException("Invalid Frankfurter payload", retryable = false)))
        assertTrue(EcbFxWorkPolicy.shouldRetry(IOException("Network unavailable")))
        assertFalse(EcbFxWorkPolicy.shouldRetry(IllegalArgumentException("Invalid request")))
    }

    @Test
    fun workerPersistsOnlyTheFallbackSnapshotWhenEcbFailsTransiently() = runBlocking {
        val receivedAt = Instant.parse("2026-12-05T23:31:00Z").toEpochMilli()
        val fallbackObservation = FxObservation(
            baseCurrency = "EUR",
            quoteCurrency = "USD",
            rate = BigDecimal("1.1712"),
            observedAtEpochMillis = Instant.parse("2026-12-04T00:00:00Z").toEpochMilli(),
            source = FrankfurterFxProvider.SOURCE_ID,
            rateType = FxRateType.REFERENCE,
            receivedAtEpochMillis = receivedAt
        )
        var primaryCalls = 0
        var fallbackCalls = 0
        val primary = object : DailyFxRateProvider {
            override suspend fun fetchDailyReferenceRates(
                currencies: Set<String>,
                startDate: LocalDate,
                endDate: LocalDate
            ): List<FxObservation> {
                primaryCalls++
                throw EcbFxProviderException("ECB temporarily unavailable", retryable = true)
            }
        }
        val fallback = object : DailyFxRateProvider {
            override suspend fun fetchDailyReferenceRates(
                currencies: Set<String>,
                startDate: LocalDate,
                endDate: LocalDate
            ): List<FxObservation> {
                fallbackCalls++
                return listOf(fallbackObservation)
            }
        }
        val worker = worker(EcbFxTransport { error("The injected provider must be used") }).apply {
            syncFactory = {
                EcbFxSync(
                    FallbackFxRateProvider(primary, fallback),
                    FxObservationRepository(database.fxObservationDao())
                )
            }
        }

        val result = worker.doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals(1, (result as ListenableWorker.Result.Success).outputData.getInt("observations_saved", -1))
        assertEquals(1, primaryCalls)
        assertEquals(1, fallbackCalls)
        assertEquals(1, database.fxObservationDao().count())
        val stored = FxObservationRepository(database.fxObservationDao()).observationsAsOf(
            FrankfurterFxProvider.SOURCE_ID,
            FxRateType.REFERENCE,
            receivedAt,
            10 * 24 * 60 * 60 * 1000L
        )
        assertEquals(listOf(fallbackObservation), stored)
    }

    @Test
    fun cancellationDuringProviderFetchIsPropagatedInsteadOfConvertedToAWorkResult() = runBlocking {
        val cancellation = CancellationException("Provider call cancelled")
        val provider = object : DailyFxRateProvider {
            override suspend fun fetchDailyReferenceRates(
                currencies: Set<String>,
                startDate: LocalDate,
                endDate: LocalDate
            ): List<FxObservation> {
                throw cancellation
            }
        }
        val worker = worker(EcbFxTransport { error("Transport must not be called") }).apply {
            syncFactory = {
                EcbFxSync(provider, FxObservationRepository(database.fxObservationDao()))
            }
        }

        val thrown = try {
            worker.doWork()
            fail("Expected worker cancellation to propagate")
            null
        } catch (error: CancellationException) {
            error
        }

        assertEquals(cancellation.message, thrown?.message)
        assertEquals(0, database.fxObservationDao().count())
    }
}
