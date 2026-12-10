package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #291: the liquidity rule needs the average daily traded value of the last 20 sessions, point in time. */
class AverageDailyTradedValueTest {
    private val day = 86_400_000L

    private fun session(
        index: Int,
        close: String = "10",
        volume: String? = "1000",
        receivedAt: Long = index * day + 1,
        basis: MarketPriceBasis = MarketPriceBasis.RAW
    ) = MarketPriceObservation(
        instrumentId = "ABC", currency = "USD", price = BigDecimal(close), observedAtEpochMillis = index * day,
        source = "EODHD", basis = basis, receivedAtEpochMillis = receivedAt, listingId = "listing-xnas",
        volume = volume?.let(::BigDecimal)
    )

    private fun calculate(observations: List<MarketPriceObservation>, knownAt: Long = 30 * day, fx: String = "0.9") =
        AverageDailyTradedValue.calculate(observations, "ABC", "listing-xnas", "USD", knownAt, BigDecimal(fx))

    @Test fun averagesCloseTimesVolumeOfTheLastTwentySessionsInBaseCurrency() {
        // Sessions 1..25: only 6..25 count; each trades close × volume = 10 × 1000 = 10 000 USD, except session 25.
        val sessions = (1..24).map { session(it) } + session(25, close = "20")
        val result = requireNotNull(calculate(sessions))

        // (19 × 10 000 + 20 000) / 20 = 10 500 USD × 0.9 = 9 450 EUR.
        assertEquals(0, result.valueBaseCurrency.compareTo(BigDecimal("9450")))
        assertEquals(25 * day, result.latestSessionObservedAtEpochMillis)
    }

    @Test fun fewerThanTwentySessionsOrAMissingVolumeMeansNoValue() {
        assertNull(calculate((1..19).map { session(it) }))
        assertNull(calculate((1..19).map { session(it) } + session(20, volume = null)))
    }

    @Test fun usesOnlyRawRevisionsKnownAtTheEvaluation() {
        val sessions = (1..20).map { session(it) }
        val laterRevision = session(20, close = "1000", receivedAt = 31 * day)
        val adjusted = session(20, close = "1000", basis = MarketPriceBasis.SPLIT_ADJUSTED)
        val result = requireNotNull(calculate(sessions + laterRevision + adjusted))
        assertEquals(0, result.valueBaseCurrency.compareTo(BigDecimal("9000")))

        assertNull(calculate(sessions, knownAt = 19 * day))
    }

    @Test fun latestRevisionOfASessionWinsWhenItWasAlreadyKnown() {
        val sessions = (1..20).map { session(it) }
        val corrected = session(20, volume = "3000", receivedAt = 20 * day + 5)
        // Session 20 trades 30 000 instead of 10 000: (19 × 10 000 + 30 000) / 20 = 11 000 × 0.9.
        assertEquals(0, requireNotNull(calculate(sessions + corrected)).valueBaseCurrency.compareTo(BigDecimal("9900")))
    }
}
