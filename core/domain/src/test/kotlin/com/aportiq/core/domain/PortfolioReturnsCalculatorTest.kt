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
            // The ending value includes a deposit of 30 made since the prior valuation.
            PortfolioValuation(2L, d("160"), externalFlowSincePrevious = d("30"))
        )

        val result = PortfolioReturnsCalculator.calculateTwr(valuations)

        // (130 / 100) * ((160 - 30) / 130) - 1 = 30%.
        assertEquals(0, result.compareTo(d("0.30")))
    }

    @Test
    fun timeWeightedReturnAccountsForWithdrawalsWithTheirSign() {
        val valuations = listOf(
            PortfolioValuation(0L, d("100")),
            // Portfolio value fell to 90 after a withdrawal of 20; investment return was +10%.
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

        assertEquals(0, result.compareTo(d("0.10")))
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

        // XIRR is approximately 13.4%; the second contribution was invested for only half a year.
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

    private companion object {
        const val MILLIS_PER_YEAR = 365L * 24L * 60L * 60L * 1000L
    }
}
