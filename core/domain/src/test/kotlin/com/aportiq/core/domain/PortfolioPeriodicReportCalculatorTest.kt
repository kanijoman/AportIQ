package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

        assertTrue(report.twr.compareTo(d("0")) == 0)
        assertEquals(d("40"), report.netExternalFlowsByCurrency.getValue("EUR"))
        assertEquals(d("0.75"), report.feesByCurrency.getValue("EUR"))
        assertEquals(1, report.operationCounts.getValue(LedgerType.DEPOSIT))
        assertEquals(1, report.operationCounts.getValue(LedgerType.WITHDRAWAL))
        assertEquals(1, report.operationCounts.getValue(LedgerType.BUY))
        assertEquals(1, report.operationCounts.getValue(LedgerType.SELL))
        assertEquals(1, report.operationCounts.getValue(LedgerType.TRANSFER_OUT))
        assertEquals(1, report.operationCounts.getValue(LedgerType.TRANSFER_IN))
        assertEquals(6, report.operations.size)
        assertEquals(true, report.operations.any {
            it.type == LedgerType.BUY && it.fee.compareTo(d("0.50")) == 0
        })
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
    fun reversalAfterPeriodEndKeepsTheOriginalInPeriodTotalsRegression() {
        val report = PortfolioPeriodicReportCalculator.calculate(
            input(
                events = listOf(
                    event("original", LedgerType.BUY, "-20", fee = "2", at = 400L),
                    event("late-reversal", LedgerType.BUY, "-20", fee = "2", at = 1_500L, reverses = "original")
                )
            )
        )

        assertEquals(mapOf("EUR" to d("2")), report.feesByCurrency)
        assertEquals(mapOf(LedgerType.BUY to 1), report.operationCounts)
        assertEquals(listOf(400L), report.operations.map { it.occurredAtEpochMillis })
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
    @Test
    fun globalCollectionKeepsPortfoliosAndBaseCurrenciesSeparate() {
        val first = input(events = listOf(event("first-deposit", LedgerType.DEPOSIT, "100")))
        val second = first.copy(
            portfolioId = "portfolio-2",
            portfolioName = "USD reserve",
            baseCurrency = "USD",
            ledgerEvents = listOf(event("second-deposit", LedgerType.DEPOSIT, "200", "USD"))
        )
        val collection = PortfolioPeriodicReportCollectionCalculator.calculate(listOf(second, first))

        assertEquals(listOf("portfolio-1", "portfolio-2"), collection.reports.map { it.portfolioId })
        assertEquals(d("100"), collection.reports[0].netExternalFlowsByCurrency.getValue("EUR"))
        assertEquals(d("200"), collection.reports[1].netExternalFlowsByCurrency.getValue("USD"))
        assertEquals(d("100"), collection.reports[0].openingEquity)
        assertEquals(d("100"), collection.reports[1].openingEquity)
    }

    @Test
    fun globalCollectionRejectsDuplicatePortfolioAndDifferentUtcReportingDates() {
        val first = input()
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioPeriodicReportCollectionCalculator.calculate(listOf(first, first))
        }
        val sameUtcDatesDifferentCaptureTimes = first.copy(
            portfolioId = "portfolio-2",
            periodStartEpochMillis = 200L,
            periodEndEpochMillis = 1_100L,
            valuations = listOf(PortfolioValuation(200L, d("100")), PortfolioValuation(1_100L, d("120")))
        )
        assertEquals(2, PortfolioPeriodicReportCollectionCalculator.calculate(
            listOf(first, sameUtcDatesDifferentCaptureTimes)
        ).reports.size)
        val differentUtcEndDate = first.copy(
            portfolioId = "portfolio-3",
            periodEndEpochMillis = 86_401_000L,
            valuations = listOf(PortfolioValuation(100L, d("100")), PortfolioValuation(86_401_000L, d("120")))
        )
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioPeriodicReportCollectionCalculator.calculate(listOf(first, differentUtcEndDate))
        }
    }

    @Test
    fun csvExportKeepsPortfolioIdentityAndEscapesNamesWithoutCrossCurrencyTotals() {
        val first = input().copy(portfolioName = "Ahorro, \"largo plazo\"")
        val second = first.copy(
            portfolioId = "portfolio-2",
            portfolioName = "Reserva",
            baseCurrency = "USD",
            ledgerEvents = listOf(event("usd-deposit", LedgerType.DEPOSIT, "20", "USD"))
        )
        val collection = PortfolioPeriodicReportCollectionCalculator.calculate(listOf(first, second))
        val csv = PortfolioPeriodicReportCsvExporter.export(collection)

        assertEquals(true, csv.contains("\"Ahorro, \"\"largo plazo\"\"\",EUR"))
        assertEquals(true, csv.contains("portfolio-1"))
        assertEquals(true, csv.contains("portfolio-2"))
        assertEquals(true, csv.contains("cash_flow,net_external_flow,USD,,,20"))
        assertEquals(true, csv.contains("operation,DEPOSIT,USD,500,,20"))
        assertEquals(false, csv.contains("global_total"))
    }

}
