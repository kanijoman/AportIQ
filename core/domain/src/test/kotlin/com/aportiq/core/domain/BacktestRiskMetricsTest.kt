package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestRiskMetricsTest {
    private fun d(value: String) = BigDecimal(value)
    private fun point(time: Long, equity: String) = BacktestEquityPoint(
        timestampEpochMillis = time,
        cashBase = d(equity),
        marketValueBase = BigDecimal.ZERO,
        dividendReceivablesBase = BigDecimal.ZERO,
        equityBase = d(equity),
        realizedPnlBase = BigDecimal.ZERO,
        unrealizedPnlBase = BigDecimal.ZERO
    )

    @Test
    fun calculatesAnnualizedReturnVolatilitySharpeSortinoAndMaximumDrawdown() {
        val curve = listOf(
            point(1L, "1000"),
            point(2L, "1200"),
            point(3L, "900"),
            point(4L, "1100"),
            point(5L, "1300")
        )
        val metrics = BacktestRiskMetricsCalculator.calculate(curve, periodsPerYear = 4)
        assertEquals(0, metrics.totalReturn.compareTo(d("0.3")))
        assertEquals(0, metrics.annualizedReturn.compareTo(d("0.3")))
        assertEquals(0, metrics.maxDrawdown.compareTo(d("-0.25")))
        assertEquals(3, metrics.maxDrawdownDurationPeriods)
        assertEquals(4, metrics.periodCount)
        assertEquals(4, metrics.observationCount - 1)
        assertEquals(true, metrics.annualizedVolatility > 0.0)
        assertEquals(true, metrics.sharpeRatio != null)
        assertEquals(true, metrics.sortinoRatio != null)
    }

    /** #206: every new peak counted as one period of drawdown, so a curve that never fell reported 1. */
    @Test
    fun curveThatNeverFallsHasNoDrawdownDurationRegression() {
        val rising = listOf(point(1L, "100"), point(2L, "110"), point(3L, "121"))
        assertEquals(0, BacktestRiskMetricsCalculator.calculate(rising, periodsPerYear = 2).maxDrawdownDurationPeriods)
        val flat = listOf(point(1L, "100"), point(2L, "100"), point(3L, "100"))
        assertEquals(0, BacktestRiskMetricsCalculator.calculate(flat, periodsPerYear = 2).maxDrawdownDurationPeriods)
    }

    @Test
    fun drawdownStillOpenAtTheEndLastsFromThePeakToTheLastPoint() {
        val curve = listOf(point(1L, "100"), point(2L, "120"), point(3L, "110"), point(4L, "105"))
        assertEquals(2, BacktestRiskMetricsCalculator.calculate(curve, periodsPerYear = 3).maxDrawdownDurationPeriods)
    }

    @Test
    fun returnsNullRiskRatiosWhenThereIsNoVolatilityOrNoDownside() {
        val curve = listOf(point(1L, "100"), point(2L, "110"), point(3L, "121"))
        val metrics = BacktestRiskMetricsCalculator.calculate(curve, periodsPerYear = 2)
        assertEquals(0, metrics.totalReturn.compareTo(d("0.21")))
        assertEquals(0, metrics.annualizedReturn.compareTo(d("0.21")))
        assertEquals(0.0, metrics.annualizedVolatility, 0.0000001)
        assertNull(metrics.sharpeRatio)
        assertNull(metrics.sortinoRatio)
        assertNull(metrics.calmarRatio)
    }


    @Test
    fun rejectsIrregularSamplingInsteadOfPublishingMisleadingAnnualizedRatios() {
        assertThrows(IllegalArgumentException::class.java) {
            BacktestRiskMetricsCalculator.calculate(
                listOf(point(1L, "100"), point(2L, "110"), point(4L, "120")),
                periodsPerYear = 252
            )
        }
    }

    @Test
    fun rejectsInsufficientOrNonChronologicalEquityCurvesAndInvalidRiskFreeRates() {
        assertThrows(IllegalArgumentException::class.java) {
            BacktestRiskMetricsCalculator.calculate(listOf(point(1L, "100")), periodsPerYear = 252)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestRiskMetricsCalculator.calculate(listOf(point(2L, "100"), point(1L, "110")), periodsPerYear = 252)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestRiskMetricsCalculator.calculate(
                listOf(point(1L, "100"), point(2L, "110")),
                periodsPerYear = 252,
                annualRiskFreeRate = d("-1")
            )
        }
    }
}
