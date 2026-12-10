package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioReturnsCalculatorTest {
    private fun d(value: String) = BigDecimal(value)

    @Test
    fun timeWeightedReturnRemovesExternalFlowAtEachValuationBoundary() {
        val valuations = listOf(
            PortfolioValuation(0L, d("100")),
            PortfolioValuation(1L, d("130")),
            PortfolioValuation(2L, d("160"), externalFlowSincePrevious = d("30"))
        )

        val result = PortfolioReturnsCalculator.calculateTwr(valuations)

        assertEquals(0, result.compareTo(d("0.30")))
    }

    @Test
    fun timeWeightedReturnAccountsForWithdrawalsWithTheirSign() {
        val valuations = listOf(
            PortfolioValuation(0L, d("100")),
            PortfolioValuation(1L, d("90"), externalFlowSincePrevious = d("-20"))
        )

        val result = PortfolioReturnsCalculator.calculateTwr(valuations)

        assertEquals(0, result.compareTo(d("0.10")))
    }

    @Test
    fun moneyWeightedReturnMatchesOneYearManualIrrCase() {
        val result = PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(
                PortfolioCashFlow(d("100"), 0L, ExternalCashFlowType.DEPOSIT)
            ),
            terminalValue = d("110"),
            terminalAtEpochMillis = MILLIS_PER_YEAR
        )

        // Numerical root finding is approximate; assert within one part per billion.
        assertTrue(result.subtract(d("0.10")).abs() < d("0.000000001"))
    }

    @Test
    fun moneyWeightedReturnReflectsTimingOfAdditionalContribution() {
        val result = PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(
                PortfolioCashFlow(d("100"), 0L, ExternalCashFlowType.DEPOSIT),
                PortfolioCashFlow(d("100"), MILLIS_PER_YEAR / 2, ExternalCashFlowType.DEPOSIT)
            ),
            terminalValue = d("220"),
            terminalAtEpochMillis = MILLIS_PER_YEAR
        )

        assertTrue(result > d("0.13"))
        assertTrue(result < d("0.14"))
    }

    @Test
    fun moneyWeightedReturnTreatsWithdrawalsAsPositiveInvestorCashFlows() {
        val result = PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(
                PortfolioCashFlow(d("100"), 0L, ExternalCashFlowType.DEPOSIT),
                PortfolioCashFlow(d("20"), MILLIS_PER_YEAR / 2, ExternalCashFlowType.WITHDRAWAL)
            ),
            terminalValue = d("90"),
            terminalAtEpochMillis = MILLIS_PER_YEAR
        )

        assertTrue(result > BigDecimal.ZERO)
    }

    @Test(expected = IllegalArgumentException::class)
    fun timeWeightedReturnRequiresAtLeastTwoIncreasingValuations() {
        PortfolioReturnsCalculator.calculateTwr(
            listOf(PortfolioValuation(0L, d("100")))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun timeWeightedReturnRejectsNonPositiveOpeningCapital() {
        PortfolioReturnsCalculator.calculateTwr(
            listOf(
                PortfolioValuation(0L, BigDecimal.ZERO),
                PortfolioValuation(1L, d("10"))
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun moneyWeightedReturnRequiresBothInvestmentAndTerminalCashFlows() {
        PortfolioReturnsCalculator.calculateMwr(
            cashFlows = emptyList(),
            terminalValue = d("100"),
            terminalAtEpochMillis = MILLIS_PER_YEAR
        )
    }


    @Test
    fun moneyWeightedReturnIsInvariantToCashFlowScale() {
        val scales = listOf("0.000000000001", "1", "1000000000000000000000000000000")

        scales.forEach { scale ->
            val result = PortfolioReturnsCalculator.calculateMwr(
                cashFlows = listOf(
                    PortfolioCashFlow(d(scale), 0L, ExternalCashFlowType.DEPOSIT)
                ),
                terminalValue = d(scale).multiply(d("1.10")),
                terminalAtEpochMillis = MILLIS_PER_YEAR
            )

            assertTrue(
                "Expected 10% for cash-flow scale $scale, got $result",
                result.subtract(d("0.10")).abs() < d("0.000000001")
            )
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun timeWeightedReturnRejectsEqualValuationTimestamps() {
        PortfolioReturnsCalculator.calculateTwr(
            listOf(PortfolioValuation(10L, d("100")), PortfolioValuation(10L, d("110")))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun timeWeightedReturnRejectsDecreasingValuationTimestamps() {
        PortfolioReturnsCalculator.calculateTwr(
            listOf(PortfolioValuation(11L, d("100")), PortfolioValuation(10L, d("110")))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun timeWeightedReturnRejectsExternalFlowOnOpeningValuation() {
        PortfolioReturnsCalculator.calculateTwr(
            listOf(
                PortfolioValuation(0L, d("100"), externalFlowSincePrevious = d("10")),
                PortfolioValuation(1L, d("110"))
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun timeWeightedReturnRejectsExternalFlowLargerThanEndingEquity() {
        PortfolioReturnsCalculator.calculateTwr(
            listOf(
                PortfolioValuation(0L, d("100")),
                PortfolioValuation(1L, d("10"), externalFlowSincePrevious = d("20"))
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun timeWeightedReturnRejectsNegativeEquityAtAnyBoundary() {
        PortfolioReturnsCalculator.calculateTwr(
            listOf(PortfolioValuation(0L, d("100")), PortfolioValuation(1L, d("-1")))
        )
    }

    @Test
    fun moneyWeightedReturnAggregatesOpposingFlowsAtTheSameInstant() {
        val result = PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(
                PortfolioCashFlow(d("100"), 0L, ExternalCashFlowType.DEPOSIT),
                PortfolioCashFlow(d("20"), 0L, ExternalCashFlowType.WITHDRAWAL)
            ),
            terminalValue = d("88"),
            terminalAtEpochMillis = MILLIS_PER_YEAR
        )

        assertTrue(result.subtract(d("0.10")).abs() < d("0.000000001"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun moneyWeightedReturnRejectsMultipleCashFlowSignChanges() {
        PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(
                PortfolioCashFlow(d("100"), 0L, ExternalCashFlowType.DEPOSIT),
                PortfolioCashFlow(d("30"), MILLIS_PER_YEAR / 3, ExternalCashFlowType.WITHDRAWAL),
                PortfolioCashFlow(d("20"), MILLIS_PER_YEAR * 2 / 3, ExternalCashFlowType.DEPOSIT)
            ),
            terminalValue = d("110"),
            terminalAtEpochMillis = MILLIS_PER_YEAR
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun moneyWeightedReturnRejectsFlowAtTerminalValuation() {
        PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(
                PortfolioCashFlow(d("100"), MILLIS_PER_YEAR, ExternalCashFlowType.DEPOSIT)
            ),
            terminalValue = d("110"),
            terminalAtEpochMillis = MILLIS_PER_YEAR
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun moneyWeightedReturnRejectsFlowAfterTerminalValuation() {
        PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(
                PortfolioCashFlow(d("100"), MILLIS_PER_YEAR + 1, ExternalCashFlowType.DEPOSIT)
            ),
            terminalValue = d("110"),
            terminalAtEpochMillis = MILLIS_PER_YEAR
        )
    }

    @Test
    fun timeWeightedReturnKeepsABoundedPrecisionOverManySubperiodsRegression() {
        val valuations = (0..300).map { index ->
            PortfolioValuation(
                valuationAtEpochMillis = index.toLong(),
                totalEquity = d("100").add(BigDecimal(index).divide(d("3"), 20, java.math.RoundingMode.HALF_EVEN))
            )
        }

        val result = PortfolioReturnsCalculator.calculateTwr(valuations)

        assertTrue(
            "TWR precision grew to ${result.precision()} digits",
            result.precision() <= java.math.MathContext.DECIMAL128.precision
        )
        assertTrue(result.subtract(BigDecimal.ONE).abs() < d("0.000000000001"))
    }

    @Test
    fun moneyWeightedReturnSolvesAFortyYearHorizonRegression() {
        val terminal = d("1.07").pow(40).multiply(d("100"))

        val result = PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(PortfolioCashFlow(d("100"), 0L, ExternalCashFlowType.DEPOSIT)),
            terminalValue = terminal,
            terminalAtEpochMillis = 40L * MILLIS_PER_YEAR
        )

        assertTrue(result.subtract(d("0.07")).abs() < d("0.000000001"))
    }

    @Test
    fun moneyWeightedReturnSolvesAShortWindowWithAHugeAnnualizedReturnRegression() {
        val sevenDays = 7L * 24L * 60L * 60L * 1000L

        val result = PortfolioReturnsCalculator.calculateMwr(
            cashFlows = listOf(PortfolioCashFlow(d("100"), 0L, ExternalCashFlowType.DEPOSIT)),
            terminalValue = d("150"),
            terminalAtEpochMillis = sevenDays
        )

        val expected = Math.pow(1.5, 365.0 / 7.0) - 1.0
        assertTrue(Math.abs(result.toDouble() / expected - 1.0) < 1e-9)
    }

    private companion object {
        const val MILLIS_PER_YEAR = 365L * 24L * 60L * 60L * 1000L
    }
}
