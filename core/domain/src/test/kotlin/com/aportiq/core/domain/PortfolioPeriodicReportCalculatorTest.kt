package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PortfolioPeriodicReportCalculatorTest {
    private fun d(value: String) = BigDecimal(value)

    private fun event(
        id: String,
        type: LedgerType,
        amount: String,
        currency: String = "EUR",
        fee: String = "0",
        at: Long = 500L,
        reverses: String? = null
    ) = LedgerEvent(
        id = id,
        type = type,
        currency = currency,
        cashAmount = d(amount),
        fee = d(fee),
        occurredAtEpochMillis = at,
        reversesEventId = reverses
    )

    private fun input(
        events: List<LedgerEvent> = emptyList(),
        start: Long = 100L,
        end: Long = 1_000L
    ) = PortfolioPeriodicReportInput(
        portfolioId = "portfolio-1",
        portfolioName = "Ahorro",
        baseCurrency = "EUR",
        periodStartEpochMillis = start,
        periodEndEpochMillis = end,
        valuations = listOf(
            PortfolioValuation(start, d("100")),
            PortfolioValuation(end, d("120"), d("20"))
        ),
        ledgerEvents = events
    )

    @Test
    fun calculatesTwrFlowsFeesAndOperationCountsForTheSelectedPeriod() {
        val report = PortfolioPeriodicReportCalculator.calculate(
            input(
                events = listOf(
                    event("deposit", LedgerType.DEPOSIT, "50"),
                    event("withdrawal", LedgerType.WITHDRAWAL, "-10"),
                    event("buy", LedgerType.BUY, "-30", fee = "0.50"),
                    event("sell", LedgerType.SELL, "12", fee = "0.25"),
                    event("transfer-out", LedgerType.TRANSFER_OUT, "-5", at = 600L),
                    event("transfer-in", LedgerType.TRANSFER_IN, "5", at = 600L),
                    event("outside", LedgerType.DEPOSIT, "999", at = 1_001L)
                )
            )
        )

        assertEquals(d("0"), report.twr)
        assertEquals(d("40"), report.netExternalFlowsByCurrency.getValue("EUR"))
        assertEquals(d("0.75"), report.feesByCurrency.getValue("EUR"))
        assertEquals(1, report.operationCounts.getValue(LedgerType.DEPOSIT))
        assertEquals(1, report.operationCounts.getValue(LedgerType.WITHDRAWAL))
        assertEquals(1, report.operationCounts.getValue(LedgerType.BUY))
        assertEquals(1, report.operationCounts.getValue(LedgerType.SELL))
        assertEquals(1, report.operationCounts.getValue(LedgerType.TRANSFER_OUT))
        assertEquals(1, report.operationCounts.getValue(LedgerType.TRANSFER_IN))
        assertEquals(d("100"), report.openingEquity)
        assertEquals(d("120"), report.closingEquity)
    }

    @Test
    fun aggregatesFlowsAndFeesByTheirOriginalCurrencyWithoutImplicitFx() {
        val report = PortfolioPeriodicReportCalculator.calculate(
            input(
                events = listOf(
                    event("deposit-eur", LedgerType.DEPOSIT, "100", "EUR"),
                    event("deposit-usd", LedgerType.DEPOSIT, "50", "USD"),
                    event("buy-usd", LedgerType.BUY, "-10", "USD", fee = "1.25")
                )
            )
        )

        assertEquals(d("100"), report.netExternalFlowsByCurrency.getValue("EUR"))
        assertEquals(d("50"), report.netExternalFlowsByCurrency.getValue("USD"))
        assertEquals(d("1.25"), report.feesByCurrency.getValue("USD"))
        assertEquals(false, report.netExternalFlowsByCurrency.containsKey("GBP"))
    }

    @Test
    fun excludesBothAnEventAndItsCompensatingReversalFromPeriodTotals() {
        val report = PortfolioPeriodicReportCalculator.calculate(
            input(
                events = listOf(
                    event("original", LedgerType.BUY, "-20", fee = "2", at = 400L),
                    event("reversal", LedgerType.BUY, "-20", fee = "2", at = 700L, reverses = "original")
                )
            )
        )

        assertEquals(emptyMap<String, BigDecimal>(), report.feesByCurrency)
        assertEquals(emptyMap<LedgerType, Int>(), report.operationCounts)
    }

    @Test
    fun rejectsInvalidPeriodValuationBoundariesAndCurrencyMismatches() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioPeriodicReportCalculator.calculate(input(start = 1_000L, end = 100L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioPeriodicReportCalculator.calculate(
                input().copy(valuations = listOf(PortfolioValuation(101L, d("100")), PortfolioValuation(1_000L, d("120"))))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioPeriodicReportCalculator.calculate(
                input().copy(baseCurrency = "EURO")
            )
        }
    }

    @Test
    fun rejectsBenchmarkOrRiskSectionsFromAnotherPeriodOrCurrency() {
        val comparison = BenchmarkComparisonResult(
            startAtEpochMillis = 100L,
            endAtEpochMillis = 999L,
            portfolioTwr = d("0"),
            benchmarkReturn = d("0.01"),
            excessReturn = d("-0.01"),
            benchmarkId = "global",
            benchmarkVersion = "1",
            baseCurrency = "EUR"
        )
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioPeriodicReportCalculator.calculate(input().copy(benchmarkComparison = comparison))
        }
    }
}
