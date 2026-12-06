package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.aportiq.core.data.EcbFxProvider
import com.aportiq.core.data.EcbFxProviderException
import com.aportiq.core.data.FrankfurterFxProviderException
import com.aportiq.core.data.EcbFxSync
import com.aportiq.core.data.EcbFxTransport
import com.aportiq.core.data.FxObservationDatabase
import com.aportiq.core.data.FxObservationRepository
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
    fun cancellationIsPropagatedInsteadOfConvertedToAWorkResult() = runBlocking {
        val cancellation = CancellationException("Worker stopped")
        val worker = worker(EcbFxTransport { error("Transport must not be called") }).apply {
            syncFactory = { throw cancellation }
        }

        val thrown = try {
            runBlocking { worker.doWork() }
            fail("Expected worker cancellation to propagate")
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
        assertEquals(0, database.fxObservationDao().count())
    }
}
