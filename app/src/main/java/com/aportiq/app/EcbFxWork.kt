package com.aportiq.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.aportiq.core.data.EcbFxProvider
import com.aportiq.core.data.EcbFxProviderException
import com.aportiq.core.data.FallbackFxRateProvider
import com.aportiq.core.data.FrankfurterFxProvider
import com.aportiq.core.data.FrankfurterFxProviderException
import com.aportiq.core.data.EcbFxSync
import com.aportiq.core.data.FxObservationDatabase
import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.PortfolioDatabase
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

internal data class EcbFxSyncWindow(
    val startDate: LocalDate,
    val endDate: LocalDate
) {
    companion object {
        const val LOOKBACK_DAYS = 7L
        const val MAX_BACKFILL_DAYS = 5L * 366L

        /**
         * Last [LOOKBACK_DAYS] days, extended back to the earliest ledger event (minus the same
         * lookback, so a rate observed before a weekend operation is included) so historical
         * foreign-currency operations can be priced (#208); capped at [MAX_BACKFILL_DAYS].
         */
        fun forInstant(instant: Instant, earliestEventAt: Instant? = null): EcbFxSyncWindow {
            val endDate = instant.atZone(ZoneOffset.UTC).toLocalDate()
            val recentStart = endDate.minusDays(LOOKBACK_DAYS)
            val eventStart = earliestEventAt?.atZone(ZoneOffset.UTC)?.toLocalDate()?.minusDays(LOOKBACK_DAYS)
            val startDate = listOfNotNull(recentStart, eventStart).min()
            return EcbFxSyncWindow(
                startDate = maxOf(startDate, endDate.minusDays(MAX_BACKFILL_DAYS)),
                endDate = endDate
            )
        }
    }
}

internal object EcbFxWorkPolicy {
    fun shouldRetry(error: Throwable): Boolean = when (error) {
        is EcbFxProviderException -> error.retryable
        is FrankfurterFxProviderException -> error.retryable
        is IOException -> true
        else -> false
    }
}

/**
 * Schedules a best-effort daily reference-rate refresh, preferring ECB and
 * falling back to Frankfurter when ECB has no usable snapshot.
 * WorkManager may defer execution; this is not an exact-time market trigger.
 */
class EcbFxWorkScheduler(private val workManager: WorkManager) {
    companion object {
        const val UNIQUE_WORK_NAME = "ecb-fx-reference-sync"
        const val WORK_TAG = "fx-reference-sync"
        const val REPEAT_INTERVAL_HOURS = 24L
        const val FLEX_INTERVAL_HOURS = 6L
    }

    fun schedule() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<EcbFxSyncWorker>(
            REPEAT_INTERVAL_HOURS,
            TimeUnit.HOURS,
            FLEX_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS
            )
            .addTag(WORK_TAG)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}

class EcbFxSyncWorker(
    appContext: Context,
    workerParameters: WorkerParameters
) : CoroutineWorker(appContext, workerParameters) {
    internal var now: () -> Instant = Instant::now
    internal var syncFactory: () -> EcbFxSync = { createDefaultSync(applicationContext) }
    internal var earliestEventProvider: suspend () -> Instant? = {
        PortfolioDatabase.get(applicationContext).portfolioDao().earliestLedgerEventAt()
            ?.let(Instant::ofEpochMilli)
    }

    private fun createDefaultSync(context: Context): EcbFxSync {
        val database = FxObservationDatabase.get(context)
        return EcbFxSync(
            provider = FallbackFxRateProvider(
                primary = EcbFxProvider(),
                fallback = FrankfurterFxProvider()
            ),
            repository = FxObservationRepository(database.fxObservationDao())
        )
    }

    override suspend fun doWork(): Result {
        return try {
            val window = EcbFxSyncWindow.forInstant(now(), earliestEventProvider())
            val sync = syncFactory()
            val savedCount = sync.sync(
                currencies = SUPPORTED_QUOTE_CURRENCIES,
                startDate = window.startDate,
                endDate = window.endDate
            )
            Result.success(
                workDataOf(
                    "observations_saved" to savedCount,
                    "window_start" to window.startDate.toString(),
                    "window_end" to window.endDate.toString()
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (EcbFxWorkPolicy.shouldRetry(error)) {
                Result.retry()
            } else {
                Result.failure(workDataOf("error_type" to error.javaClass.simpleName))
            }
        }
    }

    private companion object {
        val SUPPORTED_QUOTE_CURRENCIES = setOf("USD", "GBP")
    }
}
