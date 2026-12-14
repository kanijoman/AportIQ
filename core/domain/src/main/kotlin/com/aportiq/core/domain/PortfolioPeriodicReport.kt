package com.aportiq.core.domain

import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneOffset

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
    val riskReport: PortfolioRiskReport? = null,
    /**
     * Owner flows in base currency with their exact instant and event FX (see [ExternalCashFlowsBase]);
     * null means the MWR is not provided, never approximated from the valuations.
     */
    val externalFlows: List<PortfolioCashFlow>? = null
)

data class PortfolioReportOperation(
    val occurredAtEpochMillis: Long,
    val type: LedgerType,
    val currency: String,
    val cashAmount: BigDecimal,
    val fee: BigDecimal,
    val instrumentId: String?,
    val listingId: String?
)

data class PortfolioPeriodicReport(
    val portfolioId: String,
    val portfolioName: String,
    val baseCurrency: String,
    val periodStartEpochMillis: Long,
    val periodEndEpochMillis: Long,
    val openingEquity: BigDecimal,
    val closingEquity: BigDecimal,
    /** Net owner contributions, retained in each event's original currency. */
    val netExternalFlowsByCurrency: Map<String, BigDecimal>,
    /** Trading fees, retained in each event's original currency. */
    val feesByCurrency: Map<String, BigDecimal>,
    val operationCounts: Map<LedgerType, Int>,
    val operations: List<PortfolioReportOperation>,
    val twr: BigDecimal,
    /** The valuations [twr] was linked from. */
    val returnsCoverage: ReturnsCoverage,
    /** Money-weighted return over the same period, or the reason it is unavailable. */
    val mwr: MwrOutcome,
    val benchmarkComparison: BenchmarkComparisonResult?,
    val riskReport: PortfolioRiskReport?
)

/**
 * A global report is a collection of separately scoped portfolio reports.
 * It deliberately does not sum portfolios with different owners or currencies.
 */
data class PortfolioPeriodicReportCollection(
    val periodStartEpochMillis: Long,
    val periodEndEpochMillis: Long,
    val reports: List<PortfolioPeriodicReport>
)

object PortfolioPeriodicReportCalculator {
    fun calculate(input: PortfolioPeriodicReportInput): PortfolioPeriodicReport {
        require(input.portfolioId.isNotBlank()) { "Portfolio ID is required" }
        require(input.portfolioName.isNotBlank()) { "Portfolio name is required" }
        require(input.baseCurrency.matches(Regex("[A-Z]{3}"))) { "Base currency must be an uppercase ISO currency code" }
        require(input.periodStartEpochMillis >= 0L &&
            input.periodEndEpochMillis > input.periodStartEpochMillis
        ) { "Report period must be a positive, non-negative interval" }
        require(input.valuations.size >= 2) { "A periodic report requires at least two valuations" }
        require(input.valuations.first().valuationAtEpochMillis == input.periodStartEpochMillis &&
            input.valuations.last().valuationAtEpochMillis == input.periodEndEpochMillis
        ) { "Valuations must match the exact report period boundaries" }
        require(input.valuations.all {
            it.valuationAtEpochMillis in input.periodStartEpochMillis..input.periodEndEpochMillis
        }) { "Valuation lies outside the report period" }

        val twr = PortfolioReturnsCalculator.calculateTwr(input.valuations)
        input.benchmarkComparison?.let { benchmark ->
            require(benchmark.startAtEpochMillis == input.periodStartEpochMillis &&
                benchmark.endAtEpochMillis == input.periodEndEpochMillis
            ) { "Benchmark comparison must match the report period" }
            require(benchmark.baseCurrency == input.baseCurrency) {
                "Benchmark comparison must use the portfolio base currency"
            }
            require(benchmark.portfolioTwr.compareTo(twr) == 0) {
                "Benchmark comparison must use the same portfolio TWR as the report"
            }
        }
        input.riskReport?.let { risk ->
            require(risk.baseCurrency == input.baseCurrency) {
                "Risk report must use the portfolio base currency"
            }
            require(risk.metrics.periodStartEpochMillis == input.periodStartEpochMillis &&
                risk.metrics.periodEndEpochMillis == input.periodEndEpochMillis
            ) { "Risk report must match the report period" }
        }

        // Ordinary event reversals cancel both their original and compensating
        // rows for period totals, but only when the reversal itself happened by the
        // period end (point-in-time: the period valuations still contain an original
        // that was reversed later). Transfer pairs remain visible as operations but
        // never count as owner cash flows.
        val reversedIds = input.ledgerEvents
            .filter { it.reversesEventId != null && it.occurredAtEpochMillis <= input.periodEndEpochMillis }
            .flatMap { listOf(it.id, requireNotNull(it.reversesEventId)) }
            .toSet()
        val effectivePeriodEvents = input.ledgerEvents.filter { event ->
            event.occurredAtEpochMillis in input.periodStartEpochMillis..input.periodEndEpochMillis &&
                (event.id.isBlank() || event.id !in reversedIds)
        }

        val flows = mutableMapOf<String, BigDecimal>()
        val fees = mutableMapOf<String, BigDecimal>()
        effectivePeriodEvents.forEach { event ->
            when (event.type) {
                LedgerType.DEPOSIT -> flows[event.currency] =
                    (flows[event.currency] ?: BigDecimal.ZERO).add(event.cashAmount.abs())
                LedgerType.WITHDRAWAL -> flows[event.currency] =
                    (flows[event.currency] ?: BigDecimal.ZERO).subtract(event.cashAmount.abs())
                else -> Unit
            }
            if (event.type == LedgerType.BUY || event.type == LedgerType.SELL) {
                if (event.fee.signum() > 0) {
                    fees[event.currency] = (fees[event.currency] ?: BigDecimal.ZERO).add(event.fee)
                }
            }
        }
        val counts = effectivePeriodEvents.groupingBy(LedgerEvent::type).eachCount()

        return PortfolioPeriodicReport(
            portfolioId = input.portfolioId,
            portfolioName = input.portfolioName,
            baseCurrency = input.baseCurrency,
            periodStartEpochMillis = input.periodStartEpochMillis,
            periodEndEpochMillis = input.periodEndEpochMillis,
            openingEquity = input.valuations.first().totalEquity,
            closingEquity = input.valuations.last().totalEquity,
            netExternalFlowsByCurrency = flows.toSortedMap(),
            feesByCurrency = fees.toSortedMap(),
            operationCounts = counts.toSortedMap(compareBy(LedgerType::name)),
            operations = effectivePeriodEvents
                .sortedWith(compareBy<LedgerEvent> { it.occurredAtEpochMillis }.thenBy { it.id })
                .map { event ->
                    PortfolioReportOperation(
                        occurredAtEpochMillis = event.occurredAtEpochMillis,
                        type = event.type,
                        currency = event.currency,
                        cashAmount = event.cashAmount,
                        fee = event.fee,
                        instrumentId = event.instrumentId,
                        listingId = event.listingId
                    )
                },
            twr = twr,
            returnsCoverage = ReturnsCoverage.of(input.valuations),
            mwr = PeriodicReportMwr.of(
                input.valuations.first().totalEquity, input.valuations.last().totalEquity,
                input.periodStartEpochMillis, input.periodEndEpochMillis, input.externalFlows
            ),
            benchmarkComparison = input.benchmarkComparison,
            riskReport = input.riskReport
        )
    }
}

object PortfolioPeriodicReportCollectionCalculator {
    fun calculate(inputs: List<PortfolioPeriodicReportInput>): PortfolioPeriodicReportCollection {
        require(inputs.isNotEmpty()) { "At least one portfolio report is required" }
        require(inputs.map { it.portfolioId }.distinct().size == inputs.size) {
            "A portfolio can appear only once in a global report"
        }
        fun utcDate(epochMillis: Long) =
            Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC).toLocalDate()
        val startDate = utcDate(inputs.first().periodStartEpochMillis)
        val endDate = utcDate(inputs.first().periodEndEpochMillis)
        require(inputs.all {
            utcDate(it.periodStartEpochMillis) == startDate &&
                utcDate(it.periodEndEpochMillis) == endDate
        }) {
            "Global report portfolios must use the same UTC start and end dates"
        }
        val start = inputs.first().periodStartEpochMillis
        val end = inputs.first().periodEndEpochMillis
        return PortfolioPeriodicReportCollection(
            periodStartEpochMillis = start,
            periodEndEpochMillis = end,
            reports = inputs.map(PortfolioPeriodicReportCalculator::calculate)
                .sortedBy(PortfolioPeriodicReport::portfolioId)
        )
    }
}

/** CSV rows are portfolio-scoped; no cross-currency or cross-portfolio total is fabricated. */
object PortfolioPeriodicReportCsvExporter {
    fun export(collection: PortfolioPeriodicReportCollection): String {
        val rows = mutableListOf(
            listOf("portfolio_id", "portfolio_name", "base_currency", "period_start_epoch_ms",
                "period_end_epoch_ms", "section", "metric", "currency", "occurred_at_epoch_ms", "detail", "value")
        )
        collection.reports.forEach { report ->
            fun row(
                section: String,
                metric: String,
                currency: String = "",
                occurredAt: String = "",
                detail: String = "",
                value: String
            ) {
                rows += listOf(
                    report.portfolioId, report.portfolioName, report.baseCurrency,
                    report.periodStartEpochMillis.toString(), report.periodEndEpochMillis.toString(),
                    section, metric, currency, occurredAt, detail, value
                )
            }
            row("equity", "opening", value = report.openingEquity.toPlainString())
            row("equity", "closing", value = report.closingEquity.toPlainString())
            row("return", "twr", value = report.twr.toPlainString())
            (report.mwr as? MwrOutcome.Available)?.let {
                row("return", "mwr", value = it.annualizedRate.toPlainString())
            }
            report.netExternalFlowsByCurrency.forEach { (currency, amount) ->
                row("cash_flow", "net_external_flow", currency = currency, value = amount.toPlainString())
            }
            report.feesByCurrency.forEach { (currency, amount) ->
                row("cost", "fees", currency = currency, value = amount.toPlainString())
            }
            report.operationCounts.forEach { (type, count) ->
                row("operations", type.name, value = count.toString())
            }
            report.operations.forEach { operation ->
                val detail = listOfNotNull(
                    operation.instrumentId?.let { "instrument=$it" },
                    operation.listingId?.let { "listing=$it" },
                    operation.fee.takeIf { it.signum() > 0 }?.let { "fee=${it.toPlainString()}" }
                ).joinToString(";")
                row(
                    section = "operation",
                    metric = operation.type.name,
                    currency = operation.currency,
                    occurredAt = operation.occurredAtEpochMillis.toString(),
                    detail = detail,
                    value = operation.cashAmount.toPlainString()
                )
            }
            report.benchmarkComparison?.let {
                row("benchmark", "${it.benchmarkId}@${it.benchmarkVersion}", value = it.benchmarkReturn.toPlainString())
                row("benchmark", "excess_return", value = it.excessReturn.toPlainString())
            }
            report.riskReport?.let {
                row("risk", "annualized_volatility", value = it.metrics.annualizedVolatility.toPlainString())
                row("risk", "maximum_drawdown", value = it.metrics.maximumDrawdown.toPlainString())
                row("risk", "asset_hhi", value = it.concentration.assetHhi.toPlainString())
                row("risk", "asset_class_hhi", value = it.concentration.assetClassHhi.toPlainString())
                row("risk", "quote_currency_hhi", value = it.concentration.quoteCurrencyHhi.toPlainString())
            }
        }
        return rows.joinToString("\n") { row -> row.joinToString(",") { csv(it) } }
    }

    private fun csv(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else value
}
