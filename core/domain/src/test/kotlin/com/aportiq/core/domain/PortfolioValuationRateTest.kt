package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** #288: the pre-trade gate converts an order with the same FX selection the valuation uses. */
class PortfolioValuationRateTest {
    private val day = 86_400_000L
    private val at = 10 * day
    private val eurUsd =
        FxObservation("EUR", "USD", BigDecimal("1.25"), at - day, "ECB", receivedAtEpochMillis = at - day)

    private fun rate(from: String, to: String, observations: List<FxObservation> = listOf(eurUsd)) =
        PortfolioPerformanceCalculator.valuationRate(
            from, to, at, maxDataAgeMillis = 4 * day, fxObservations = observations
        )

    @Test fun directInverseAndSameCurrencyRates() {
        assertEquals(0, BigDecimal("1.25").compareTo(rate("EUR", "USD")))
        assertEquals(0, BigDecimal("0.8").compareTo(rate("USD", "EUR")))
        assertEquals(0, BigDecimal.ONE.compareTo(rate("EUR", "EUR", observations = emptyList())))
    }

    @Test fun aStaleOrMissingRateIsNotInvented() {
        val stale = eurUsd.copy(observedAtEpochMillis = at - 5 * day, receivedAtEpochMillis = at - 5 * day)
        assertThrows(LedgerException::class.java) { rate("USD", "EUR", observations = listOf(stale)) }
        assertThrows(LedgerException::class.java) { rate("GBP", "EUR") }
    }
}
