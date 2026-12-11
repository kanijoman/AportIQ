package com.aportiq.core.domain

import java.math.BigDecimal
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #291: the liquidity rule needs the average daily traded value of the last 20 sessions, point in time. */
class AverageDailyTradedValueTest {
    private val day = 86_400_000L

    /** Epoch of the index-th weekday (1 = Monday 1970-01-05, 6 = the next Monday): sessions never fall on weekends. */
    private fun weekday(index: Int) = (3L + (index - 1) / 5 * 7 + (index - 1) % 5 + 1) * day

    private fun session(
        index: Int,
        close: String = "10",
        volume: String? = "1000",
        receivedAt: Long = weekday(index) + 1,
        basis: MarketPriceBasis = MarketPriceBasis.RAW
    ) = MarketPriceObservation(
        instrumentId = "ABC", currency = "USD", price = BigDecimal(close), observedAtEpochMillis = weekday(index),
        source = "EODHD", basis = basis, receivedAtEpochMillis = receivedAt, listingId = "listing-xnas",
        volume = volume?.let(::BigDecimal)
    )

    private fun calculate(observations: List<MarketPriceObservation>, knownAt: Long = 60 * day, fx: String = "0.9") =
        AverageDailyTradedValue.calculate(
            observations, "ABC", "listing-xnas", "USD", knownAt, BigDecimal(fx), ZoneOffset.UTC
        )

    @Test fun averagesCloseTimesVolumeOfTheLastTwentySessionsInBaseCurrency() {
        // Sessions 1..25: only 6..25 count; each trades close × volume = 10 × 1000 = 10 000 USD, except session 25.
        val sessions = (1..24).map { session(it) } + session(25, close = "20")
        val result = requireNotNull(calculate(sessions))

        // (19 × 10 000 + 20 000) / 20 = 10 500 USD × 0.9 = 9 450 EUR.
        assertEquals(0, result.valueBaseCurrency.compareTo(BigDecimal("9450")))
        assertEquals(weekday(25), result.latestSessionObservedAtEpochMillis)
    }

    @Test fun fewerThanTwentySessionsOrAMissingVolumeMeansNoValue() {
        assertNull(calculate((1..19).map { session(it) }))
        assertNull(calculate((1..19).map { session(it) } + session(20, volume = null)))
    }

    @Test fun usesOnlyRawRevisionsKnownAtTheEvaluation() {
        val sessions = (1..20).map { session(it) }
        val laterRevision = session(20, close = "1000", receivedAt = 61 * day)
        val adjusted = session(20, close = "1000", basis = MarketPriceBasis.SPLIT_ADJUSTED)
        val result = requireNotNull(calculate(sessions + laterRevision + adjusted))
        assertEquals(0, result.valueBaseCurrency.compareTo(BigDecimal("9000")))

        assertNull(calculate(sessions, knownAt = weekday(19)))
    }

    @Test fun latestRevisionOfASessionWinsWhenItWasAlreadyKnown() {
        val sessions = (1..20).map { session(it) }
        val corrected = session(20, volume = "3000", receivedAt = weekday(20) + 5)
        // Session 20 trades 30 000 instead of 10 000: (19 × 10 000 + 30 000) / 20 = 11 000 × 0.9.
        assertEquals(0, requireNotNull(calculate(sessions + corrected)).valueBaseCurrency.compareTo(BigDecimal("9900")))
    }

    /** #322: a session missing from the data is not a session that traded nothing; it must not shrink the divisor. */
    @Test fun missingSessionsInsideTheWindowGiveNoValueRegression() {
        // 25 weekdays, but only 20 observed: five whole sessions are absent between the oldest and the newest.
        val sessions = (1..25).filter { it % 5 != 0 }.map { session(it) }
        assertEquals(20, sessions.size)
        assertNull(calculate(sessions))
    }

    @Test fun aFewMissingWeekdaysAreTolerableAsHolidaysAndWeekendsNeverCount() {
        // 22 weekdays with two absent (holidays): 20 sessions across 30 calendar days still give a value.
        val sessions = (1..22).filter { it != 8 && it != 15 }.map { session(it) }
        assertEquals(0, requireNotNull(calculate(sessions)).valueBaseCurrency.compareTo(BigDecimal("9000")))
        // Three absent weekdays are over the tolerance.
        assertNull(calculate((1..23).filter { it != 8 && it != 15 && it != 20 }.map { session(it) }))
    }
}
