package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** The average daily traded value of a listing and the session it reaches up to. */
data class TradedValue(
    val valueBaseCurrency: BigDecimal,
    val latestSessionObservedAtEpochMillis: Long
)

/**
 * Average daily traded value (close × volume) of the last [SESSIONS] sessions of one listing, point in time: only RAW
 * prices observed and received by `knownAt`, the latest revision of each session known then. Fewer sessions, or a
 * session without volume, give no value, so the liquidity rule rejects (fail closed). The average is converted with
 * one FX rate, the one current at the evaluation: it measures liquidity, not a valuation.
 */
object AverageDailyTradedValue {
    const val SESSIONS = 20
    private const val SCALE = 2

    @Suppress("LongParameterList") // the identity of the listing plus the instant and the FX rate, all required
    fun calculate(
        observations: List<MarketPriceObservation>,
        instrumentId: String,
        listingId: String,
        currency: String,
        knownAtEpochMillis: Long,
        fxRateToBaseCurrency: BigDecimal
    ): TradedValue? {
        require(fxRateToBaseCurrency.signum() > 0) { "FX rate to base currency must be positive" }
        val sessions = observations.asSequence()
            .filter { it.instrumentId == instrumentId && it.listingId == listingId && it.currency == currency }
            .groupBy { it.observedAtEpochMillis }
            .mapNotNull { (_, revisions) -> MarketPriceSelection.latestRaw(revisions.asSequence(), knownAtEpochMillis) }
            .sortedByDescending { it.observedAtEpochMillis }
            .take(SESSIONS)
        val volumes = sessions.mapNotNull { it.volume }.filter { it.signum() >= 0 }
        if (sessions.size < SESSIONS || volumes.size < SESSIONS) return null
        val total = sessions.zip(volumes).fold(BigDecimal.ZERO) { sum, (session, volume) ->
            sum.add(session.price.multiply(volume))
        }
        val average = total.divide(BigDecimal(SESSIONS), MathContext.DECIMAL128)
        return TradedValue(
            valueBaseCurrency = average.multiply(fxRateToBaseCurrency).setScale(SCALE, RoundingMode.HALF_EVEN),
            latestSessionObservedAtEpochMillis = sessions.first().observedAtEpochMillis
        )
    }
}
