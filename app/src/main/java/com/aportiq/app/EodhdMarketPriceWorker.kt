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
import com.aportiq.core.data.EodhdMarketPriceSyncUseCase
import com.aportiq.core.data.MarketPriceObservationDatabase
import com.aportiq.core.data.MarketPriceObservationRepository
import com.aportiq.core.data.MarketPriceProviderException
import com.aportiq.core.data.MarketPriceSyncResult
import com.aportiq.core.data.MarketPriceSyncStatus
import com.aportiq.core.data.MarketSessionOverrideRepository
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioRepository
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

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
) {
    fun toDisplayText(): String {
        if (outcome == EodhdMarketPriceSyncOutcome.NEVER_RUN) {
            return "Sin sincronizaciones EODHD automáticas registradas."
        }
        val attempt = lastAttemptAtEpochMillis.takeIf { it > 0L }
            ?.let { Instant.ofEpochMilli(it).toString() } ?: "desconocido"
        val success = lastSuccessAtEpochMillis.takeIf { it > 0L }
            ?.let { Instant.ofEpochMilli(it).toString() } ?: "ninguna"
        val result = when (outcome) {
            EodhdMarketPriceSyncOutcome.NEVER_RUN -> "sin ejecutar"
            EodhdMarketPriceSyncOutcome.NOT_CONFIGURED -> "token no configurado"
            EodhdMarketPriceSyncOutcome.SUCCEEDED -> "correcta"
            EodhdMarketPriceSyncOutcome.EMPTY -> "correcta, sin cierres nuevos"
            EodhdMarketPriceSyncOutcome.RETRYABLE_FAILURE -> "fallo transitorio; se reintentará"
            EodhdMarketPriceSyncOutcome.PERMANENT_FAILURE -> "fallo permanente; requiere revisión"
        }
        val error = lastError?.let { " · error: $it" }.orEmpty()
        return "EODHD: $result · último intento $attempt · última correcta $success · " +
            "${lastObservationCount} cierres en la última sincronización$error"
    }
}

/** Durable, sanitized operational status. Never stores provider response or exception messages. */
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

    fun recordSuccess(atEpochMillis: Long, observationCount: Int, providerReturnedEmpty: Boolean = false) {
        require(atEpochMillis >= 0L && observationCount >= 0)
        check(
            preferences.edit()
                .putLong(KEY_LAST_ATTEMPT, atEpochMillis)
                .putLong(KEY_LAST_SUCCESS, atEpochMillis)
                .putInt(KEY_COUNT, observationCount)
                .putString(
                    KEY_OUTCOME,
                    if (providerReturnedEmpty) EodhdMarketPriceSyncOutcome.EMPTY.name
                    else EodhdMarketPriceSyncOutcome.SUCCEEDED.name
                )
                .remove(KEY_ERROR)
                .commit()
        ) { "Unable to persist EODHD synchronization status" }
    }

    fun recordAttempt(
        atEpochMillis: Long,
        outcome: EodhdMarketPriceSyncOutcome,
        errorType: String? = null
    ) {
        require(atEpochMillis >= 0L)
        require(outcome != EodhdMarketPriceSyncOutcome.NEVER_RUN)
        require(errorType == null || errorType.matches(Regex("[A-Za-z0-9_$]+")))
        check(
            preferences.edit()
                .putLong(KEY_LAST_ATTEMPT, atEpochMillis)
                .putString(KEY_OUTCOME, outcome.name)
                .putString(KEY_ERROR, errorType)
                .commit()
        ) { "Unable to persist EODHD synchronization status" }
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

/**
 * Best-effort daily EOD refresh. WorkManager may defer execution inside its
 * flex window; this is deliberately not an exact-time market-close trigger.
 */
class EodhdMarketPriceWorkScheduler(private val workManager: WorkManager) {
    fun schedule() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<EodhdMarketPriceWorker>(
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

    companion object {
        const val UNIQUE_WORK_NAME = "eodhd-market-price-sync"
        const val WORK_TAG = "eodhd-market-price-sync"
        const val REPEAT_INTERVAL_HOURS = 24L
        const val FLEX_INTERVAL_HOURS = 6L
    }
}

class EodhdMarketPriceWorker(
    appContext: Context,
    workerParameters: WorkerParameters
) : CoroutineWorker(appContext, workerParameters) {
    internal var nowEpochMillis: () -> Long = { Instant.now().toEpochMilli() }
    internal var tokenReader: () -> String? = { EodhdCredentialStore(applicationContext).read() }
    private var activeToken: String? = null
    internal var syncAction: suspend (Long, Long) -> MarketPriceSyncResult = { from, to ->
        val token = requireNotNull(activeToken) { "EODHD token is not configured" }
        val marketDatabase = MarketPriceObservationDatabase.get(applicationContext)
        val sessionOverrides = MarketSessionOverrideRepository(marketDatabase.marketSessionOverrideDao())
        EodhdMarketPriceSyncUseCase(
            portfolioRepository = PortfolioRepository(PortfolioDatabase.get(applicationContext).portfolioDao()),
            marketPriceRepository = MarketPriceObservationRepository(marketDatabase.marketPriceObservationDao()),
            provider = com.aportiq.core.data.EodhdMarketPriceProvider(
                apiToken = token,
                sessionOverrideLookup = { exchange, date -> sessionOverrides.findLatest(exchange, date) }
            ),
            nowEpochMillis = nowEpochMillis
        ).sync(from, to)
    }
    internal var syncStatusStore = EodhdMarketPriceSyncStatusStore(applicationContext)

    override suspend fun doWork(): Result {
        val now = nowEpochMillis()
        if (now < 0L) {
            syncStatusStore.recordAttempt(
                atEpochMillis = 0L,
                outcome = EodhdMarketPriceSyncOutcome.PERMANENT_FAILURE,
                errorType = "InvalidClock"
            )
            return Result.success(workDataOf("status" to "permanent_failure", "error_type" to "InvalidClock"))
        }

        val token = try {
            tokenReader()?.takeIf(String::isNotBlank)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            syncStatusStore.recordAttempt(
                now,
                EodhdMarketPriceSyncOutcome.PERMANENT_FAILURE,
                failure.javaClass.simpleName
            )
            return Result.success(workDataOf("status" to "permanent_failure", "error_type" to failure.javaClass.simpleName))
        }

        if (token == null) {
            syncStatusStore.recordAttempt(now, EodhdMarketPriceSyncOutcome.NOT_CONFIGURED)
            return Result.success(workDataOf("status" to "not_configured"))
        }

        activeToken = token
        return try {
            val from = (now - LOOKBACK_DAYS * MILLIS_PER_DAY).coerceAtLeast(0L)
            val result = syncAction(from, now)
            syncStatusStore.recordSuccess(
                now,
                result.observationCount,
                providerReturnedEmpty = result.status == MarketPriceSyncStatus.EMPTY
            )
            Result.success(
                workDataOf(
                    "observations_saved" to result.observationCount,
                    "window_start" to from,
                    "window_end" to now
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val errorType = failure.javaClass.simpleName
            val retryable = when (failure) {
                is MarketPriceProviderException -> failure.retryable
                is IOException -> true
                else -> false
            }
            syncStatusStore.recordAttempt(
                now,
                if (retryable) EodhdMarketPriceSyncOutcome.RETRYABLE_FAILURE
                else EodhdMarketPriceSyncOutcome.PERMANENT_FAILURE,
                errorType
            )
            if (retryable) Result.retry()
            else Result.success(workDataOf("status" to "permanent_failure", "error_type" to errorType))
        } finally {
            activeToken = null
        }
    }

    internal companion object {
        const val LOOKBACK_DAYS = 30L
        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1_000L
    }
}
