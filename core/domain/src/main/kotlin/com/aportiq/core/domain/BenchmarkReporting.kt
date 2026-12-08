package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext

/**
 * Immutable, versioned benchmark composition. Component weights are fractions
 * and must sum exactly to one.
 */
data class BenchmarkComponent(val componentId: String, val weight: BigDecimal)

data class BenchmarkDefinition(
    val id: String,
    val version: String,
    val baseCurrency: String,
    val components: List<BenchmarkComponent>
) {
    init {
        require(id.isNotBlank()) { "Benchmark id cannot be blank" }
        require(version.isNotBlank()) { "Benchmark version cannot be blank" }
        require(baseCurrency.matches(Regex("[A-Z]{3}"))) { "Benchmark currency must be an ISO currency code" }
        require(components.isNotEmpty()) { "Benchmark requires at least one component" }
        require(components.all { it.componentId.isNotBlank() && it.weight.signum() > 0 }) {
            "Benchmark components require ids and positive weights"
        }
        require(components.map { it.componentId }.distinct().size == components.size) {
            "Benchmark component ids must be unique"
        }
        require(components.fold(BigDecimal.ZERO) { total, component -> total.add(component.weight) }
            .compareTo(BigDecimal.ONE) == 0) { "Benchmark component weights must sum to one" }
    }
}

/** Period return is a decimal fraction: 0.05 means +5%, not an index level. */
data class BenchmarkReturnObservation(
    val componentId: String,
    val periodEndEpochMillis: Long,
    val returnRate: BigDecimal
)

data class BenchmarkPeriodReturn(
    val periodEndEpochMillis: Long,
    val returnRate: BigDecimal
)

data class BenchmarkComparisonResult(
    val startAtEpochMillis: Long,
    val endAtEpochMillis: Long,
    val portfolioTwr: BigDecimal,
    val benchmarkReturn: BigDecimal,
    /** Arithmetic difference between two comparable cumulative returns; not alpha attribution. */
    val excessReturn: BigDecimal,
    val benchmarkId: String,
    val benchmarkVersion: String,
    val baseCurrency: String
)

object BenchmarkCompositeCalculator {
    fun calculate(
        definition: BenchmarkDefinition,
        observations: List<BenchmarkReturnObservation>
    ): List<BenchmarkPeriodReturn> {
        require(observations.isNotEmpty()) { "Benchmark observations cannot be empty" }
        require(observations.all { it.componentId in definition.components.map(BenchmarkComponent::componentId) }) {
            "Observation references a component outside the benchmark definition"
        }
        require(observations.all { it.periodEndEpochMillis >= 0L && it.returnRate > BigDecimal("-1") }) {
            "Observation timestamps must be non-negative and returns greater than -100%"
        }
        require(observations.groupBy { it.periodEndEpochMillis to it.componentId }
            .values.all { it.size == 1 }) { "Duplicate component observation for a period" }

        val componentsById = definition.components.associateBy(BenchmarkComponent::componentId)
        return observations.groupBy(BenchmarkReturnObservation::periodEndEpochMillis)
            .toSortedMap()
            .map { (periodEnd, periodObservations) ->
                val byComponent = periodObservations.associateBy(BenchmarkReturnObservation::componentId)
                require(byComponent.keys == componentsById.keys) {
                    "Every benchmark component must have an observation for every period"
                }
                val weightedReturn = definition.components.fold(BigDecimal.ZERO) { total, component ->
                    total.add(component.weight.multiply(byComponent.getValue(component.componentId).returnRate))
                }
                BenchmarkPeriodReturn(periodEnd, weightedReturn)
            }
    }
}

object BenchmarkComparisonCalculator {
    fun compare(
        definition: BenchmarkDefinition,
        portfolioValuations: List<PortfolioValuation>,
        benchmarkReturns: List<BenchmarkPeriodReturn>
    ): BenchmarkComparisonResult {
        require(portfolioValuations.size >= 2) { "Comparison requires at least two portfolio valuations" }
        require(portfolioValuations.first().externalFlowSincePrevious.compareTo(BigDecimal.ZERO) == 0) {
            "First portfolio valuation cannot include a preceding external flow"
        }
        require(portfolioValuations.zipWithNext().all { (a, b) ->
            b.valuationAtEpochMillis > a.valuationAtEpochMillis
        }) { "Portfolio valuation timestamps must be strictly increasing" }
        require(benchmarkReturns.isNotEmpty()) { "Benchmark returns cannot be empty" }
        require(benchmarkReturns.all { it.returnRate > BigDecimal("-1") }) {
            "Benchmark period returns must be greater than -100%"
        }
        require(benchmarkReturns.zipWithNext().all { (a, b) ->
            b.periodEndEpochMillis > a.periodEndEpochMillis
        }) { "Benchmark period ends must be strictly increasing" }

        val expectedEnds = portfolioValuations.drop(1).map(PortfolioValuation::valuationAtEpochMillis)
        val actualEnds = benchmarkReturns.map(BenchmarkPeriodReturn::periodEndEpochMillis)
        require(actualEnds == expectedEnds) {
            "Benchmark period ends must match every portfolio valuation boundary"
        }

        val portfolioTwr = PortfolioReturnsCalculator.calculateTwr(portfolioValuations)
        val benchmarkGrowth = benchmarkReturns.fold(BigDecimal.ONE) { growth, period ->
            growth.multiply(BigDecimal.ONE.add(period.returnRate), MathContext.DECIMAL128)
        }
        val benchmarkCumulativeReturn = benchmarkGrowth.subtract(BigDecimal.ONE)
        return BenchmarkComparisonResult(
            startAtEpochMillis = portfolioValuations.first().valuationAtEpochMillis,
            endAtEpochMillis = portfolioValuations.last().valuationAtEpochMillis,
            portfolioTwr = portfolioTwr,
            benchmarkReturn = benchmarkCumulativeReturn,
            excessReturn = portfolioTwr.subtract(benchmarkCumulativeReturn),
            benchmarkId = definition.id,
            benchmarkVersion = definition.version,
            baseCurrency = definition.baseCurrency
        )
    }
}
