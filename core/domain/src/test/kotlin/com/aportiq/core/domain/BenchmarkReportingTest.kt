package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BenchmarkReportingTest {
    private fun d(value: String) = BigDecimal(value)

    private val definition = BenchmarkDefinition(
        id = "global-balanced",
        version = "1",
        baseCurrency = "EUR",
        components = listOf(
            BenchmarkComponent("equity", d("0.60")),
            BenchmarkComponent("bond", d("0.40"))
        )
    )

    @Test
    fun compositeWeightsComponentReturnsAndGeometricallyLinksPeriods() {
        val result = BenchmarkCompositeCalculator.calculate(
            definition,
            listOf(
                BenchmarkReturnObservation("equity", 1L, d("0.10")),
                BenchmarkReturnObservation("bond", 1L, d("0.00")),
                BenchmarkReturnObservation("equity", 2L, d("-0.05")),
                BenchmarkReturnObservation("bond", 2L, d("0.05"))
            )
        )

        assertEquals(2, result.size)
        assertEquals(0, result[0].returnRate.compareTo(d("0.060")))
        assertEquals(0, result[1].returnRate.compareTo(d("-0.010")))
    }

    @Test
    fun compositeRejectsMissingComponentForAnyPeriod() {
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkCompositeCalculator.calculate(
                definition,
                listOf(BenchmarkReturnObservation("equity", 1L, d("0.10")))
            )
        }
    }

    @Test
    fun compositeRejectsDuplicateComponentPeriodObservation() {
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkCompositeCalculator.calculate(
                definition,
                listOf(
                    BenchmarkReturnObservation("equity", 1L, d("0.10")),
                    BenchmarkReturnObservation("equity", 1L, d("0.11")),
                    BenchmarkReturnObservation("bond", 1L, d("0.00"))
                )
            )
        }
    }

    @Test
    fun comparisonAlignsExactPeriodEndsAndReportsArithmeticExcess() {
        val result = BenchmarkComparisonCalculator.compare(
            definition,
            listOf(
                PortfolioValuation(0L, d("100")),
                PortfolioValuation(1L, d("110"))
            ),
            listOf(BenchmarkPeriodReturn(1L, d("0.06")))
        )

        assertEquals(0, result.portfolioTwr.compareTo(d("0.10")))
        assertEquals(0, result.benchmarkReturn.compareTo(d("0.06")))
        assertEquals(0, result.excessReturn.compareTo(d("0.04")))
        assertEquals("global-balanced", result.benchmarkId)
        assertEquals("1", result.benchmarkVersion)
        assertEquals("EUR", result.baseCurrency)
    }

    @Test
    fun comparisonRejectsMismatchedValuationAndBenchmarkBoundaries() {
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkComparisonCalculator.compare(
                definition,
                listOf(
                    PortfolioValuation(0L, d("100")),
                    PortfolioValuation(2L, d("110"))
                ),
                listOf(BenchmarkPeriodReturn(1L, d("0.06")))
            )
        }
    }
}
