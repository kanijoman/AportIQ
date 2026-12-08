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
import com.aportiq.core.data.FxObservationDatabase
import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.MarketPriceObservationDatabase
import com.aportiq.core.data.MarketPriceObservationRepository
import com.aportiq.core.data.PortfolioDatabase
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Best-effort daily UTC-calendar capture. WorkManager's 24h/flex schedule is
 * intentionally not represented as an exact market-close trigger.
 */
class PortfolioRiskSnapshotWorkScheduler(private val workManager: WorkManager) {
    companion object {
        const val UNIQUE_WORK_NAME = "portfolio-risk-daily-snapshot"
        const val WORK_TAG = "portfolio-risk-snapshot"
        const val REPEAT_INTERVAL_HOURS = 24L
        const val FLEX_INTERVAL_HOURS = 6L
    }

    fun schedule() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<PortfolioRiskSnapshotWorker>(
            REPEAT_INTERVAL_HOURS,
            TimeUnit.HOURS,
            FLEX_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
            .addTag(WORK_TAG)
            .build()
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}

class PortfolioRiskSnapshotWorker(
    appContext: Context,
    workerParameters: WorkerParameters
) : CoroutineWorker(appContext, workerParameters) {
    override suspend fun doWork(): Result = try {
        val portfolioDatabase = PortfolioDatabase.get(applicationContext)
        val marketDatabase = MarketPriceObservationDatabase.get(applicationContext)
        val fxDatabase = FxObservationDatabase.get(applicationContext)
        val result = PortfolioRiskSnapshotCapture(
            portfolios = portfolioDatabase.portfolioDao(),
            snapshots = portfolioDatabase.portfolioValuationSnapshotDao(),
            marketPrices = MarketPriceObservationRepository(marketDatabase.marketPriceObservationDao()),
            fxObservations = FxObservationRepository(fxDatabase.fxObservationDao())
        ).captureAll()
        Result.success(
            workDataOf(
                "snapshots_captured" to result.captured,
                "snapshots_already_captured" to result.alreadyCaptured,
                "snapshots_incomplete" to result.incomplete
            )
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Result.retry()
    }
}
