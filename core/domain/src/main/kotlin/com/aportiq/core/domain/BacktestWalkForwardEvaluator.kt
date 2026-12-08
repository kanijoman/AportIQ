package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Benchmark return with its publication timestamp, so an OOS fold cannot consume a
 * benchmark observation that was published after the fold ended.
 */
data class PointInTimeBenchmarkReturnObservation(
    val componentId: String,
    val periodEndEpochMillis: Long,
    val availableAtEpochMillis: Long,
    val returnRate: BigDecimal
) {
    init {
        require(componentId.isNotBlank())
        require(periodEndEpochMillis >= 0L && availableAtEpochMillis >= 0L)
    }
}

data class BacktestWalkForwardFoldInput(
    val foldIndex: Int,
    val testIntents: List<BacktestTradeIntent>,
    val benchmarkObservations: List<PointInTimeBenchmarkReturnObservation>
) {
    init {
        require(foldIndex >= 0)
    }
}

data class BacktestWalkForwardFoldResult(
    val fold: BacktestWalkForwardFold,
    val runResult: BacktestRunResult,
    val benchmarkComparison: BenchmarkComparisonResult
)

data class BacktestWalkForwardSummary(
    val meanPortfolioTwr: BigDecimal,
    val medianPortfolioTwr: BigDecimal,
    val meanBenchmarkReturn: BigDecimal,
    val meanExcessReturn: BigDecimal,
    val portfolioTwrSampleStdDev: Double,
    val foldCount: Int,
    val testWindowsContiguous: Boolean,
    val gapCount: Int,
    val totalOosDurationMillis: Long
)

data class BacktestWalkForwardEvaluationResult(
    val folds: List<BacktestWalkForwardFoldResult>,
    val universeBasis: BacktestUniverseBasis,
    val survivorshipBiasRisk: Boolean,
    val summary: BacktestWalkForwardSummary
)

/**
 * Executes the already-selected out-of-sample intents for each planned fold.
 *
 * Training and validation are deliberately not executed here: the caller must fit/select
 * its strategy using only those windows and supply only the resulting test-window intents.
 * Every fold is an independent cash-reset experiment; fold returns are not linked into a
 * continuous equity curve.
 */
object BacktestWalkForwardEvaluator {
    fun evaluate(
        dataset: BacktestDataset,
        request: BacktestRunRequest,
        config: BacktestWalkForwardConfig,
        benchmark: BenchmarkDefinition,
        foldInputs: List<BacktestWalkForwardFoldInput>
    ): BacktestWalkForwardEvaluationResult {
        require(request.requirePointInTimeUniverse) {
            "Walk-forward evaluation requires point-in-time universe enforcement"
        }
        require(dataset.manifest.universeBasis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP) {
            "Walk-forward evaluation requires a point-in-time universe dataset"
        }
        val universeCoverageStart = requireNotNull(dataset.manifest.universeCoverageStartAtEpochMillis)
        val universeCoverageEnd = requireNotNull(dataset.manifest.universeCoverageEndExclusiveEpochMillis)
        require(universeCoverageStart <= request.startAtEpochMillis &&
            universeCoverageEnd > request.endAtEpochMillis) {
            "Point-in-time universe history must cover train, validation and test windows"
        }
        require(dataset.universeMembership.isNotEmpty()) {
            "Walk-forward evaluation requires non-empty universe membership history"
        }
        require(benchmark.baseCurrency == request.baseCurrency) {
            "Benchmark and portfolio base currencies must match"
        }
        require(request.initialCash.signum() > 0) {
            "Walk-forward benchmark comparison requires positive initial cash"
        }
        require(config.testDurationMillis >= 2L) {
            "Walk-forward test windows must contain distinct opening and closing valuation timestamps"
        }

        val endExclusive = try {
            Math.addExact(request.endAtEpochMillis, 1L)
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("Backtest end cannot be represented as an exclusive timestamp")
        }
        val folds = BacktestWalkForwardPlanner.plan(
            request.startAtEpochMillis,
            endExclusive,
            config
        )
        require(folds.isNotEmpty()) { "Walk-forward configuration produced no complete OOS folds" }
        require(foldInputs.map { it.foldIndex }.distinct().size == foldInputs.size) {
            "Walk-forward fold input IDs must be unique"
        }
        val inputsByIndex = foldInputs.associateBy { it.foldIndex }
        require(inputsByIndex.keys == folds.map { it.foldIndex }.toSet()) {
            "Every planned fold must have exactly one OOS input"
        }

        val results = folds.map { fold ->
            val input = requireNotNull(inputsByIndex[fold.foldIndex])
            val endInclusive = fold.test.endExclusive - 1L
            require(input.testIntents.all {
                it.generatedAtEpochMillis >= fold.test.startInclusive &&
                    it.generatedAtEpochMillis < endInclusive
            }) {
                "OOS trade intent was generated outside its fold test window or too late to fill"
            }
            require(input.benchmarkObservations.all {
                it.periodEndEpochMillis == endInclusive &&
                    it.availableAtEpochMillis <= endInclusive
            }) {
                "Benchmark observations must be available by the exact OOS fold end"
            }

            val compositeBenchmark = BenchmarkCompositeCalculator.calculate(
                benchmark,
                input.benchmarkObservations.map {
                    BenchmarkReturnObservation(it.componentId, it.periodEndEpochMillis, it.returnRate)
                }
            )
            require(compositeBenchmark.size == 1) {
                "Each OOS fold must provide exactly one aligned benchmark period"
            }

            val foldRequest = request.copy(
                runId = request.runId + "-fold-" + fold.foldIndex,
                startAtEpochMillis = fold.test.startInclusive,
                endAtEpochMillis = endInclusive,
                intents = input.testIntents
            )
            val runResult = BacktestExecutionEngine.run(dataset, foldRequest)
            val portfolioValuations = listOf(
                PortfolioValuation(fold.test.startInclusive, request.initialCash),
                PortfolioValuation(endInclusive, runResult.endingEquityBase)
            )
            val comparison = BenchmarkComparisonCalculator.compare(
                benchmark,
                portfolioValuations,
                compositeBenchmark
            )
            BacktestWalkForwardFoldResult(fold, runResult, comparison)
        }

        val portfolioReturns = results.map { it.benchmarkComparison.portfolioTwr }
        val benchmarkReturns = results.map { it.benchmarkComparison.benchmarkReturn }
        val excessReturns = results.map { it.benchmarkComparison.excessReturn }
        fun mean(values: List<BigDecimal>): BigDecimal =
            values.fold(BigDecimal.ZERO) { total, value -> total.add(value) }
                .divide(BigDecimal.valueOf(values.size.toLong()), java.math.MathContext.DECIMAL128)
        val sortedPortfolioReturns = portfolioReturns.sorted()
        val medianPortfolioReturn = if (sortedPortfolioReturns.size % 2 == 1) {
            sortedPortfolioReturns[sortedPortfolioReturns.size / 2]
        } else {
            sortedPortfolioReturns[sortedPortfolioReturns.size / 2 - 1]
                .add(sortedPortfolioReturns[sortedPortfolioReturns.size / 2])
                .divide(BigDecimal("2"), java.math.MathContext.DECIMAL128)
        }
        val meanPortfolioReturn = mean(portfolioReturns)
        val sampleStdDev = if (portfolioReturns.size > 1) {
            val variance = portfolioReturns.sumOf {
                val difference = it.toDouble() - meanPortfolioReturn.toDouble()
                difference * difference
            } / (portfolioReturns.size - 1)
            kotlin.math.sqrt(variance)
        } else 0.0
        val adjacentWindows = folds.zipWithNext()
        val gapCount = adjacentWindows.count { (previous, next) ->
            previous.test.endExclusive < next.test.startInclusive
        }
        require(adjacentWindows.none { (previous, next) ->
            previous.test.endExclusive > next.test.startInclusive
        }) { "Walk-forward OOS test windows cannot overlap" }
        val summary = BacktestWalkForwardSummary(
            meanPortfolioTwr = meanPortfolioReturn,
            medianPortfolioTwr = medianPortfolioReturn,
            meanBenchmarkReturn = mean(benchmarkReturns),
            meanExcessReturn = mean(excessReturns),
            portfolioTwrSampleStdDev = sampleStdDev,
            foldCount = results.size,
            testWindowsContiguous = gapCount == 0 && adjacentWindows.all { (previous, next) ->
                previous.test.endExclusive == next.test.startInclusive
            },
            gapCount = gapCount,
            totalOosDurationMillis = folds.sumOf { it.test.endExclusive - it.test.startInclusive }
        )

        return BacktestWalkForwardEvaluationResult(
            folds = results,
            universeBasis = dataset.manifest.universeBasis,
            survivorshipBiasRisk = false,
            summary = summary
        )
    }
}
