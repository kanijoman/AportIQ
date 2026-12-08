package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Inputs for a single-portfolio periodic report. Ledger events must come from
 * the portfolio-scoped repository query; valuation and optional report sections
 * must already use the portfolio base currency and exact report boundaries.
 */
data class PortfolioPeriodicReportInput(
    val portfolioId: String,
    val portfolioName: String,
    val baseCurrency: String,
    val periodStartEpochMillis: Long,
    val periodEndEpochMillis: Long,
    val valuations: List<PortfolioValuation>,
    val ledgerEvents: List<LedgerEvent>,
    val benchmarkComparison: BenchmarkComparisonResult? = null,
    val riskReport: PortfolioRiskReport? = null
)

data class PortfolioPeriodicReport(
    val portfolioId: String,
    val portfolioName: String,
    val baseCurrency: String,
    val periodStartEpochMillis: Long,
    val periodEndEpochMillis: Long,
    val openingEquity: BigDecimal,
    val closingEquity: BigDecimal,
    val netExternalFlowsByCurrency: Map<String, BigDecimal>,
    val feesByCurrency: Map<String, BigDecimal>,
    val operationCounts: Map<LedgerType, Int>,
    val twr: BigDecimal,
    val benchmarkComparison: BenchmarkComparisonResult?,
    val riskReport: PortfolioRiskReport?
)

object PortfolioPeriodicReportCalculator {
    fun calculate(input: PortfolioPeriodicReportInput): PortfolioPeriodicReport =
        throw UnsupportedOperationException("Periodic portfolio reporting is not implemented")
}
