package com.aportiq.core.data

import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation

/** Normalized, provider-neutral request for a bounded market-price fetch. */
data class MarketPriceSyncRequest(
    val instrumentIds: Set<String>,
    val fromEpochMillis: Long,
    val toEpochMillis: Long
) {
    init {
        require(instrumentIds.isNotEmpty()) { "At least one instrument is required" }
        require(instrumentIds.all { it.isNotBlank() }) { "Instrument IDs cannot be blank" }
        require(fromEpochMillis >= 0L) { "Start timestamp cannot be negative" }
        require(toEpochMillis >= fromEpochMillis) { "End timestamp cannot precede start timestamp" }
    }
}

/** Provider contract: return normalized observations with original timestamps and provenance. */
interface MarketPriceDataProvider {
    val sourceId: String
    suspend fun fetch(request: MarketPriceSyncRequest): List<MarketPriceObservation>
}

class MarketPriceProviderException(
    message: String,
    val retryable: Boolean,
    cause: Throwable? = null
) : Exception(message, cause)

enum class MarketPriceSyncStatus { EMPTY, PERSISTED }

data class MarketPriceSyncResult(
    val status: MarketPriceSyncStatus,
    val observationCount: Int,
    val attempts: Int
)

/**
 * Coordinates bounded provider reads and append-only persistence.
 * Only explicitly retryable provider failures are retried; validation and
 * persistence failures fail immediately and never trigger another fetch.
 */
class MarketPriceObservationSync(
    private val provider: MarketPriceDataProvider,
    private val repository: MarketPriceObservationRepository,
    private val nowEpochMillis: () -> Long,
    private val maxAttempts: Int = 3,
    private val waitBeforeRetry: suspend () -> Unit = {}
) {
    init {
        require(provider.sourceId.isNotBlank()) { "Provider source ID is required" }
        require(maxAttempts > 0) { "At least one provider attempt is required" }
    }

    suspend fun sync(
        instrumentIds: Set<String>,
        fromEpochMillis: Long,
        toEpochMillis: Long
    ): MarketPriceSyncResult {
        val request = MarketPriceSyncRequest(instrumentIds, fromEpochMillis, toEpochMillis)
        var attempts = 0
        var observations: List<MarketPriceObservation>
        while (true) {
            attempts++
            try {
                observations = provider.fetch(request)
                break
            } catch (failure: MarketPriceProviderException) {
                if (!failure.retryable || attempts >= maxAttempts) throw failure
                waitBeforeRetry()
            }
        }

        if (observations.isEmpty()) {
            return MarketPriceSyncResult(MarketPriceSyncStatus.EMPTY, 0, attempts)
        }

        val receivedAt = nowEpochMillis()
        require(receivedAt >= 0L) { "Current timestamp cannot be negative" }
        observations.forEach { observation ->
            require(observation.source == provider.sourceId) {
                "Observation source does not match provider source"
            }
            require(observation.instrumentId in request.instrumentIds) {
                "Provider returned an instrument outside the requested universe"
            }
            require(observation.observedAtEpochMillis in request.fromEpochMillis..request.toEpochMillis) {
                "Provider returned an observation outside the requested time range"
            }
            require(observation.observedAtEpochMillis <= receivedAt) {
                "Market observation cannot be from the future"
            }
            require(observation.receivedAtEpochMillis <= receivedAt) {
                "Observation receipt timestamp cannot be in the future"
            }
            require(observation.receivedAtEpochMillis >= observation.observedAtEpochMillis) {
                "Observation receipt timestamp cannot predate market timestamp"
            }
            require(observation.basis != MarketPriceBasis.UNKNOWN) {
                "Unknown market price basis cannot be persisted"
            }
        }

        // Repository validates the complete batch before issuing one Room insert.
        repository.save(observations)
        return MarketPriceSyncResult(MarketPriceSyncStatus.PERSISTED, observations.size, attempts)
    }
}
