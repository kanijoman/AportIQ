package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext

data class BacktestEquityPoint(
    val timestampEpochMillis: Long,
    val cashBase: BigDecimal,
    val marketValueBase: BigDecimal,
    val dividendReceivablesBase: BigDecimal,
    val equityBase: BigDecimal,
    val realizedPnlBase: BigDecimal,
    val unrealizedPnlBase: BigDecimal,
    val sourceTimestampEpochMillis: Long = timestampEpochMillis,
    val carriedForward: Boolean = false
) {
    init {
        require(timestampEpochMillis >= 0L && sourceTimestampEpochMillis >= 0L &&
            sourceTimestampEpochMillis <= timestampEpochMillis)
        require(carriedForward == (sourceTimestampEpochMillis < timestampEpochMillis)) {
            "Carried-forward flag must reflect the original observation timestamp"
        }
        require(cashBase.signum() >= 0 && marketValueBase.signum() >= 0 &&
            dividendReceivablesBase.signum() >= 0 && equityBase.signum() >= 0)
        require(equityBase.compareTo(cashBase.add(marketValueBase).add(dividendReceivablesBase)) == 0) {
            "Equity snapshot must reconcile cash, market value and dividend receivables"
        }
    }
}

data class BacktestRiskMetricsResult(
    val totalReturn: BigDecimal,
    val annualizedReturn: BigDecimal,
    val annualizedVolatility: Double,
    val sharpeRatio: Double?,
    val sortinoRatio: Double?,
    val maxDrawdown: BigDecimal,
    val maxDrawdownDurationPeriods: Int,
    val calmarRatio: Double?,
    val observationCount: Int,
    val periodCount: Int
)

/**
 * Calculates periodic risk metrics. The input curve must be regularly sampled;
 * callers should resample irregular market-event snapshots before calculating Sharpe/Sortino.
 */
object BacktestRiskMetricsCalculator {
    private val mc = MathContext.DECIMAL128

    fun calculate(
        equityCurve: List<BacktestEquityPoint>,
        periodsPerYear: Int,
        annualRiskFreeRate: BigDecimal = BigDecimal.ZERO
    ): BacktestRiskMetricsResult {
        require(equityCurve.size >= 2) { "At least two equity observations are required" }
        require(periodsPerYear > 0) { "Periods per year must be positive" }
        require(annualRiskFreeRate > BigDecimal("-1")) { "Annual risk-free rate must be greater than -100%" }
        require(equityCurve.zipWithNext().all { (a, b) ->
            b.timestampEpochMillis > a.timestampEpochMillis
        }) { "Equity observations must be strictly chronological" }
        val intervals = equityCurve.zipWithNext().map { (a, b) ->
            b.timestampEpochMillis - a.timestampEpochMillis
        }
        require(intervals.distinct().size == 1) {
            "Risk metrics require a regularly sampled equity curve"
        }

        val initial = equityCurve.first().equityBase
        val ending = equityCurve.last().equityBase
        require(initial.signum() > 0) { "Initial equity must be positive" }
        val returns = equityCurve.zipWithNext().map { (previous, current) ->
            require(previous.equityBase.signum() > 0) {
                "Equity cannot reach zero before the final observation"
            }
            current.equityBase.divide(previous.equityBase, mc).subtract(BigDecimal.ONE, mc).toDouble()
        }
        val totalReturn = ending.divide(initial, mc).subtract(BigDecimal.ONE, mc)
        val periodCount = returns.size
        val annualizationExponent = periodsPerYear.toDouble() / periodCount
        val annualizedReturn = if (ending.signum() == 0) {
            BigDecimal("-1")
        } else if (annualizationExponent % 1.0 == 0.0) {
            ending.divide(initial, mc).pow(annualizationExponent.toInt(), mc).subtract(BigDecimal.ONE, mc)
        } else {
            BigDecimal.valueOf(
                Math.pow(ending.divide(initial, mc).toDouble(), annualizationExponent) - 1.0
            )
        }

        val meanReturn = returns.average()
        val sampleVariance = if (returns.size > 1) {
            returns.sumOf { (it - meanReturn) * (it - meanReturn) } / (returns.size - 1)
        } else {
            0.0
        }
        val periodRiskFree = Math.pow(1.0 + annualRiskFreeRate.toDouble(), 1.0 / periodsPerYear) - 1.0
        val excessReturns = returns.map { it - periodRiskFree }
        val meanExcess = excessReturns.average()
        val annualizedVolatility = Math.sqrt(sampleVariance) * Math.sqrt(periodsPerYear.toDouble())
        val sharpe = if (sampleVariance > 0.0) {
            meanExcess / Math.sqrt(sampleVariance) * Math.sqrt(periodsPerYear.toDouble())
        } else null
        val downsideDeviation = Math.sqrt(
            excessReturns.sumOf { minOf(it, 0.0) * minOf(it, 0.0) } / excessReturns.size
        )
        val sortino = if (downsideDeviation > 0.0) {
            meanExcess / downsideDeviation * Math.sqrt(periodsPerYear.toDouble())
        } else null

        var peak = equityCurve.first().equityBase
        var peakIndex = 0
        var maxDrawdown = BigDecimal.ZERO
        var maxDrawdownDuration = 0
        var belowPeak = false
        // Duration runs from the peak to the recovery point (or to the last point if still under water);
        // a new peak without a fall in between is not a drawdown.
        equityCurve.forEachIndexed { index, point ->
            if (point.equityBase >= peak) {
                if (belowPeak) maxDrawdownDuration = maxOf(maxDrawdownDuration, index - peakIndex)
                belowPeak = false
                peak = point.equityBase
                peakIndex = index
            } else {
                belowPeak = true
                val drawdown = point.equityBase.divide(peak, mc).subtract(BigDecimal.ONE, mc)
                if (drawdown < maxDrawdown) maxDrawdown = drawdown
                maxDrawdownDuration = maxOf(maxDrawdownDuration, index - peakIndex)
            }
        }
        val calmar = if (maxDrawdown.signum() < 0) {
            annualizedReturn.toDouble() / -maxDrawdown.toDouble()
        } else null

        return BacktestRiskMetricsResult(
            totalReturn = totalReturn,
            annualizedReturn = annualizedReturn,
            annualizedVolatility = annualizedVolatility,
            sharpeRatio = sharpe,
            sortinoRatio = sortino,
            maxDrawdown = maxDrawdown,
            maxDrawdownDurationPeriods = maxDrawdownDuration,
            calmarRatio = calmar,
            observationCount = equityCurve.size,
            periodCount = periodCount
        )
    }
}
