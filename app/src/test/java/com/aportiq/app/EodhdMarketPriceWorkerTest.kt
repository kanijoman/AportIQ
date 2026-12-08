package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.aportiq.core.data.MarketPriceProviderException
import com.aportiq.core.data.MarketPriceSyncResult
import com.aportiq.core.data.MarketPriceSyncStatus
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class EodhdMarketPriceWorkerTest {
    private lateinit var context: Context
    private lateinit var statusStore: EodhdMarketPriceSyncStatusStore

    private val now = Instant.parse("2026-12-08T23:00:00Z").toEpochMilli()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(EodhdMarketPriceSyncStatusStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        statusStore = EodhdMarketPriceSyncStatusStore(context)
    }

    private fun worker(
        token: String? = "configured-token",
        action: suspend (Long, Long) -> MarketPriceSyncResult = { _, _ ->
            MarketPriceSyncResult(MarketPriceSyncStatus.PERSISTED, 3, 1)
        }
    ): EodhdMarketPriceWorker {
        return TestListenableWorkerBuilder<EodhdMarketPriceWorker>(context).build().apply {
            nowEpochMillis = { now }
            tokenReader = { token }
            syncAction = action
            syncStatusStore = statusStore
        }
    }

    @Test
    fun successfulSyncPersistsSanitizedFreshnessAndOverlappingWindow() = runBlocking {
        var requestedWindow: Pair<Long, Long>? = null
        val result = worker(action = { from, to ->
            requestedWindow = from to to
            MarketPriceSyncResult(MarketPriceSyncStatus.PERSISTED, 3, 2)
        }).doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals(now - EodhdMarketPriceWorker.LOOKBACK_DAYS * 24L * 60L * 60L * 1_000L, requestedWindow?.first)
        assertEquals(now, requestedWindow?.second)
        val status = statusStore.read()
        assertEquals(now, status.lastAttemptAtEpochMillis)
        assertEquals(now, status.lastSuccessAtEpochMillis)
        assertEquals(3, status.lastObservationCount)
        assertEquals(EodhdMarketPriceSyncOutcome.SUCCEEDED, status.outcome)
        assertTrue(status.lastError.isNullOrBlank())
    }

    @Test
    fun missingCredentialDoesNotInvokeSyncOrRequestRetry() = runBlocking {
        var invoked = false
        val result = worker(token = null, action = { _, _ ->
            invoked = true
            MarketPriceSyncResult(MarketPriceSyncStatus.EMPTY, 0, 1)
        }).doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertFalse(invoked)
        assertEquals(EodhdMarketPriceSyncOutcome.NOT_CONFIGURED, statusStore.read().outcome)
        assertEquals(0L, statusStore.read().lastSuccessAtEpochMillis)
    }

    @Test
    fun transientProviderFailureRequestsWorkManagerRetryAndKeepsLastSuccess() = runBlocking {
        statusStore.recordSuccess(now - 60_000L, 4)
        val result = worker(action = { _, _ ->
            throw MarketPriceProviderException("temporarily unavailable", retryable = true)
        }).doWork()

        assertTrue(result is ListenableWorker.Result.Retry)
        val status = statusStore.read()
        assertEquals(EodhdMarketPriceSyncOutcome.RETRYABLE_FAILURE, status.outcome)
        assertEquals(now - 60_000L, status.lastSuccessAtEpochMillis)
        assertEquals(4, status.lastObservationCount)
        assertEquals("MarketPriceProviderException", status.lastError)
    }

    @Test
    fun permanentFailureDoesNotRequestRetryOrEraseLastSuccess() = runBlocking {
        statusStore.recordSuccess(now - 60_000L, 2)
        val result = worker(action = { _, _ ->
            throw MarketPriceProviderException("invalid provider mapping", retryable = false)
        }).doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        val status = statusStore.read()
        assertEquals(EodhdMarketPriceSyncOutcome.PERMANENT_FAILURE, status.outcome)
        assertEquals(now - 60_000L, status.lastSuccessAtEpochMillis)
        assertEquals(2, status.lastObservationCount)
        assertEquals("MarketPriceProviderException", status.lastError)
    }

    @Test
    fun noVerifiedListingsIsAConfigurationOutcomeNotAnImmediateRetry() = runBlocking {
        val result = worker(action = { _, _ ->
            throw IllegalArgumentException("No active listing has a verified current mapping")
        }).doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals(EodhdMarketPriceSyncOutcome.PERMANENT_FAILURE, statusStore.read().outcome)
        assertEquals("IllegalArgumentException", statusStore.read().lastError)
    }

    @Test
    fun unexpectedIoFailureIsRetryableButErrorTextIsNeverPersisted() = runBlocking {
        val result = worker(action = { _, _ -> throw IOException("https://eodhd.com/?api_token=secret") }).doWork()

        assertTrue(result is ListenableWorker.Result.Retry)
        assertEquals("IOException", statusStore.read().lastError)
        assertFalse(statusStore.read().lastError!!.contains("secret"))
    }

    @Test
    fun emptySuccessfulSyncUpdatesFreshnessWithoutInventingObservations() = runBlocking {
        val result = worker(action = { _, _ ->
            MarketPriceSyncResult(MarketPriceSyncStatus.EMPTY, 0, 1)
        }).doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        val status = statusStore.read()
        assertEquals(EodhdMarketPriceSyncOutcome.EMPTY, status.outcome)
        assertEquals(now, status.lastSuccessAtEpochMillis)
        assertEquals(0, status.lastObservationCount)
    }

    @Test
    fun statusSurvivesStoreRecreationAndContainsOnlySanitizedErrorTypes() {
        statusStore.recordSuccess(now - 60_000L, 7)
        statusStore.recordAttempt(now, EodhdMarketPriceSyncOutcome.RETRYABLE_FAILURE, "IOException")

        val restored = EodhdMarketPriceSyncStatusStore(context).read()

        assertEquals(now, restored.lastAttemptAtEpochMillis)
        assertEquals(now - 60_000L, restored.lastSuccessAtEpochMillis)
        assertEquals(7, restored.lastObservationCount)
        assertEquals("IOException", restored.lastError)
        assertTrue(restored.toDisplayText().contains("última correcta"))
    }

    @Test
    fun cancellationPropagatesWithoutBeingConvertedIntoFailure() = runBlocking {
        val cancellation = CancellationException("cancelled")
        try {
            worker(action = { _, _ -> throw cancellation }).doWork()
            throw AssertionError("Expected cancellation to propagate")
        } catch (actual: CancellationException) {
            assertEquals(cancellation.message, actual.message)
        }
    }
}
