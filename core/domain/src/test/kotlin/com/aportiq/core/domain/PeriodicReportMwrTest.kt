package com.aportiq.core.domain

import java.math.BigDecimal
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #327: the periodic report shows the money-weighted return next to the TWR, or says why it cannot. */
class PeriodicReportMwrTest {
    private val day = 86_400_000L
    private fun d(v: String) = BigDecimal(v)
    private fun deposit(amount: String, at: Long) =
        PortfolioCashFlow(d(amount), at, ExternalCashFlowType.DEPOSIT)

    private fun report(
        opening: String, closing: String, flows: List<PortfolioCashFlow>?, end: Long = 365 * day,
        mid: PortfolioValuation? = null
    ): PortfolioPeriodicReport {
        val valuations = listOfNotNull(
            PortfolioValuation(0, d(opening)), mid, PortfolioValuation(end, d(closing))
        )
        return PortfolioPeriodicReportCalculator.calculate(
            PortfolioPeriodicReportInput("p", "Cartera", "EUR", 0, end, valuations, emptyList(), externalFlows = flows)
        )
    }

    @Test fun theRateZeroesTheNetPresentValueOfOpeningFlowsAndClosingEquity() {
        val mid = PortfolioValuation(180 * day, d("1500"), d("500"))
        val result = report("1000", "1600", listOf(deposit("500", 180 * day)), mid = mid)
        val rate = (result.mwr as MwrOutcome.Available).annualizedRate.toDouble()
        val npv = -1000.0 - 500.0 * (1 + rate).pow(-180.0 / 365.0) + 1600.0 * (1 + rate).pow(-1.0)
        assertTrue("npv $npv", kotlin.math.abs(npv) < 1e-6)
    }

    @Test fun flowsAtOrBeforeTheStartAreAlreadyInTheOpeningEquity() {
        val without = report("1000", "1100", emptyList())
        val with = report("1000", "1100", listOf(deposit("1000", 0)))
        assertEquals(without.mwr, with.mwr)
    }

    @Test fun withoutFlowsTheMwrIsNotProvidedRatherThanApproximated() {
        assertEquals(MwrOutcome.Unavailable(MwrUnavailableReason.NOT_PROVIDED), report("1000", "1100", null).mwr)
    }

    @Test fun lossOfAllEquityHasNoPositiveTerminalFlowSoItIsNotComputable() {
        val notComputable = MwrOutcome.Unavailable(MwrUnavailableReason.NOT_COMPUTABLE)
        assertEquals(notComputable, report("1000", "0", emptyList()).mwr)
    }

    private fun csv(report: PortfolioPeriodicReport) = PortfolioPeriodicReportCsvExporter.export(
        PortfolioPeriodicReportCollection(report.periodStartEpochMillis, report.periodEndEpochMillis, listOf(report))
    ).lines()

    @Test fun csvCarriesTheMwrOnlyWhenItWasComputed() {
        val computed = report("1000", "1100", emptyList())
        val value = (computed.mwr as MwrOutcome.Available).annualizedRate.toPlainString()
        assertTrue(csv(computed).any { it.endsWith(",return,mwr,,,,$value") })
        assertTrue(csv(report("1000", "1100", null)).none { it.contains(",return,mwr,") })
    }
}
