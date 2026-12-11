package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The average daily traded value of a listing and the session it reaches up to. */
data class TradedValue(
    val valueBaseCurrency: BigDecimal,
    val latestSessionObservedAtEpochMillis: Long
)

/**
 * Average daily traded value (close × volume) of the last [SESSIONS] sessions of one listing, point in time: only RAW
 * prices observed and received by `knownAt`, the latest revision of each session known then. Fewer sessions, or a
 * session without volume, give no value, so the liquidity rule rejects (fail closed). So do sessions absent from the
 * window (#322): a session the provider never published is not one that traded nothing, and dividing by 20 anyway
 * would overstate liquidity. Without a calendar in the domain, the window may lack at most [MAX_MISSING_WEEKDAYS]
 * weekdays (market holidays) between its oldest and newest session. The average is converted with
 * one FX rate, the one current at the evaluation: it measures liquidity, not a valuation.
 */
object AverageDailyTradedValue {
    const val SESSIONS = 20
    private const val SCALE = 2

    /** Weekdays the 20-session window may lack: holidays (e.g. Christmas and New Year fall within one window). */
    const val MAX_MISSING_WEEKDAYS = 2

    @Suppress("LongParameterList") // the identity of the listing plus the instant and the FX rate, all required
    fun calculate(
        observations: List<MarketPriceObservation>,
        instrumentId: String,
        listingId: String,
        currency: String,
        knownAtEpochMillis: Long,
        fxRateToBaseCurrency: BigDecimal,
        zone: ZoneId
    ): TradedValue? {
        require(fxRateToBaseCurrency.signum() > 0) { "FX rate to base currency must be positive" }
        val sessions = observations.asSequence()
            .filter { it.instrumentId == instrumentId && it.listingId == listingId && it.currency == currency }
            .groupBy { it.observedAtEpochMillis }
            .mapNotNull { (_, revisions) -> MarketPriceSelection.latestRaw(revisions.asSequence(), knownAtEpochMillis) }
            .sortedByDescending { it.observedAtEpochMillis }
            .take(SESSIONS)
        val volumes = sessions.mapNotNull { it.volume }.filter { it.signum() >= 0 }
        val complete = sessions.size == SESSIONS && volumes.size == SESSIONS &&
            missingWeekdays(sessions.map { it.observedAtEpochMillis }, zone) <= MAX_MISSING_WEEKDAYS
        if (!complete) return null
        val total = sessions.zip(volumes).fold(BigDecimal.ZERO) { sum, (session, volume) ->
            sum.add(session.price.multiply(volume))
        }
        val average = total.divide(BigDecimal(SESSIONS), MathContext.DECIMAL128)
        return TradedValue(
            valueBaseCurrency = average.multiply(fxRateToBaseCurrency).setScale(SCALE, RoundingMode.HALF_EVEN),
            latestSessionObservedAtEpochMillis = sessions.first().observedAtEpochMillis
        )
    }

    /** Weekdays (in the listing's zone) between the oldest and newest session that have no session. */
    private fun missingWeekdays(sessionTimes: List<Long>, zone: ZoneId): Int {
        val dates = sessionTimes.map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val first = dates.min()
        val days = ChronoUnit.DAYS.between(first, dates.max()).toInt()
        val weekdays = (0..days).count {
            first.plusDays(it.toLong()).dayOfWeek.let { day -> day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY }
        }
        return weekdays - dates.distinct().size
    }
}
