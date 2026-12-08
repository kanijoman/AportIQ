package com.aportiq.core.domain

import java.math.BigDecimal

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
        require(id.isNotBlank())
        require(version.isNotBlank())
        require(baseCurrency.matches(Regex("[A-Z]{3}")))
        require(components.isNotEmpty())
        require(components.all { it.componentId.isNotBlank() && it.weight.signum() > 0 })
        require(components.map { it.componentId }.distinct().size == components.size)
        require(components.fold(BigDecimal.ZERO) { total, component -> total.add(component.weight) }
            .compareTo(BigDecimal.ONE) == 0)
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
    ): List<BenchmarkPeriodReturn> = throw UnsupportedOperationException("Benchmark composite calculation not implemented")
}

object BenchmarkComparisonCalculator {
    fun compare(
        definition: BenchmarkDefinition,
        portfolioValuations: List<PortfolioValuation>,
        benchmarkReturns: List<BenchmarkPeriodReturn>
    ): BenchmarkComparisonResult = throw UnsupportedOperationException("Benchmark comparison not implemented")
}
