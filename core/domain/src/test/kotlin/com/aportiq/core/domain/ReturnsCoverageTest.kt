package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** #300: a TWR is shown with the data it rests on: how many valuations, over what span, and the widest gap. */
class ReturnsCoverageTest {
    private val day = 86_400_000L
    private fun valuation(at: Long) = PortfolioValuation(at, BigDecimal("100"))

    @Test fun measuresCountSpanAndLongestGapBetweenConsecutiveValuations() {
        val coverage = ReturnsCoverage.of(listOf(valuation(0), valuation(day), valuation(5 * day), valuation(6 * day)))
        assertEquals(4, coverage.valuationCount)
        assertEquals(6 * day, coverage.spanMillis)
        assertEquals(4 * day, coverage.longestGapMillis)
        assertEquals(6L, coverage.spanDays)
        assertEquals(4L, coverage.longestGapDays)
    }

    @Test fun twoValuationsAreOneGapAsWideAsTheSpan() {
        val coverage = ReturnsCoverage.of(listOf(valuation(10), valuation(10 + 2 * day)))
        assertEquals(coverage.spanMillis, coverage.longestGapMillis)
    }

    @Test fun fewerThanTwoValuationsHaveNoCoverageToMeasureRegression() {
        val failure = assertThrows(IllegalArgumentException::class.java) { ReturnsCoverage.of(listOf(valuation(0))) }
        assertEquals("Coverage needs at least two valuations", failure.message)
    }

    @Test fun theReportCarriesTheCoverageOfItsValuations() {
        val valuations = listOf(valuation(0), valuation(3 * day), valuation(4 * day))
        val report = PortfolioPeriodicReportCalculator.calculate(
            PortfolioPeriodicReportInput(
                "p", "Cartera", "EUR", 0, 4 * day, valuations, emptyList()
            )
        )
        assertEquals(ReturnsCoverage.of(valuations), report.returnsCoverage)
    }
}
