package com.aportiq.app

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.aportiq.core.data.MarketPriceSyncResult
import java.time.Instant

internal enum class EodhdMarketPriceSyncOutcome {
    NEVER_RUN,
    NOT_CONFIGURED,
    SUCCEEDED,
    EMPTY,
    RETRYABLE_FAILURE,
    PERMANENT_FAILURE
}

internal data class EodhdMarketPriceSyncStatus(
    val lastAttemptAtEpochMillis: Long = 0L,
    val lastSuccessAtEpochMillis: Long = 0L,
    val lastObservationCount: Int = 0,
    val outcome: EodhdMarketPriceSyncOutcome = EodhdMarketPriceSyncOutcome.NEVER_RUN,
    val lastError: String? = null
)

internal class EodhdMarketPriceSyncStatusStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun read(): EodhdMarketPriceSyncStatus = EodhdMarketPriceSyncStatus(
        lastAttemptAtEpochMillis = preferences.getLong(KEY_LAST_ATTEMPT, 0L),
        lastSuccessAtEpochMillis = preferences.getLong(KEY_LAST_SUCCESS, 0L),
        lastObservationCount = preferences.getInt(KEY_COUNT, 0),
        outcome = runCatching {
            EodhdMarketPriceSyncOutcome.valueOf(
                preferences.getString(KEY_OUTCOME, EodhdMarketPriceSyncOutcome.NEVER_RUN.name)!!
            )
        }.getOrDefault(EodhdMarketPriceSyncOutcome.NEVER_RUN),
        lastError = preferences.getString(KEY_ERROR, null)
    )

    fun recordSuccess(atEpochMillis: Long, observationCount: Int) {
        preferences.edit()
            .putLong(KEY_LAST_ATTEMPT, atEpochMillis)
            .putLong(KEY_LAST_SUCCESS, atEpochMillis)
            .putInt(KEY_COUNT, observationCount)
            .putString(
                KEY_OUTCOME,
                if (observationCount == 0) EodhdMarketPriceSyncOutcome.EMPTY.name
                else EodhdMarketPriceSyncOutcome.SUCCEEDED.name
            )
            .remove(KEY_ERROR)
            .apply()
    }

    internal fun recordAttempt(
        atEpochMillis: Long,
        outcome: EodhdMarketPriceSyncOutcome,
        errorType: String? = null
    ) {
        preferences.edit()
            .putLong(KEY_LAST_ATTEMPT, atEpochMillis)
            .putString(KEY_OUTCOME, outcome.name)
            .putString(KEY_ERROR, errorType)
            .apply()
    }

    internal companion object {
        const val PREFERENCES_NAME = "aportiq_eodhd_sync_status"
        private const val KEY_LAST_ATTEMPT = "last_attempt_at"
        private const val KEY_LAST_SUCCESS = "last_success_at"
        private const val KEY_COUNT = "last_observation_count"
        private const val KEY_OUTCOME = "outcome"
        private const val KEY_ERROR = "error_type"
    }
}

class EodhdMarketPriceWorker(
    appContext: Context,
    workerParameters: WorkerParameters
) : CoroutineWorker(appContext, workerParameters) {
    internal var nowEpochMillis: () -> Long = { Instant.now().toEpochMilli() }
    internal var tokenReader: () -> String? = { EodhdCredentialStore(applicationContext).read() }
    internal var syncAction: suspend (Long, Long) -> MarketPriceSyncResult = { _, _ ->
        throw UnsupportedOperationException("EODHD scheduled sync is not implemented")
    }
    internal var syncStatusStore = EodhdMarketPriceSyncStatusStore(applicationContext)

    override suspend fun doWork(): Result {
        throw UnsupportedOperationException("EODHD scheduled sync worker is a RED scaffold")
    }

    internal companion object {
        const val LOOKBACK_DAYS = 30L
    }
}
