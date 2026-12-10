package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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
        val staleFailure = assertThrows(LedgerException::class.java) {
            rate("USD", "EUR", observations = listOf(stale))
        }
        assertTrue(staleFailure.message.orEmpty().startsWith("Missing fresh FX observation for USD/EUR"))
        val missingFailure = assertThrows(LedgerException::class.java) { rate("GBP", "EUR") }
        assertTrue(missingFailure.message.orEmpty().startsWith("Missing fresh FX observation for GBP/EUR"))
    }

    /**
     * Regression (CodeRabbit on #295): the FX that converted an old deposit at its own date is not valuation data,
     * so the pre-trade gate must be able to tell it apart from the FX the valuation used.
     */
    @Test fun valuationFxIsReportedApartFromTheFxOfPastTransactions() {
        val atDeposit = eurUsd.copy(
            rate = BigDecimal("1.10"), observedAtEpochMillis = day / 2, receivedAtEpochMillis = day / 2
        )
        val deposit = LedgerEvent(
            type = LedgerType.DEPOSIT, currency = "USD", cashAmount = BigDecimal("1000"),
            occurredAtEpochMillis = day, id = "deposit"
        )

        val snapshot = PortfolioPerformanceCalculator.calculate(
            events = listOf(deposit), marketPrices = emptyList(), fxObservations = listOf(atDeposit, eurUsd),
            baseCurrency = "EUR", valuationAtEpochMillis = at, maxDataAgeMillis = 4 * day
        )

        assertEquals(listOf(atDeposit, eurUsd), snapshot.fxDataUsed)
        assertEquals(listOf(eurUsd), snapshot.valuationFxDataUsed)
    }
}
