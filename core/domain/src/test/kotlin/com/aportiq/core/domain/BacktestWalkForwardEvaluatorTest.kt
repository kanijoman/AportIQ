package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestWalkForwardEvaluatorTest {
    private fun d(value: String) = BigDecimal(value)
    private val definition = BenchmarkDefinition(
        id = "market", version = "1", baseCurrency = "EUR",
        components = listOf(BenchmarkComponent("index", d("1")))
    )
    private val manifest = BacktestDatasetManifest(
        datasetId = "walk-forward", version = "1", providerId = "provider",
        universeVersion = "index-pit-v1", capturedAtEpochMillis = 80L,
        priceBasis = BacktestPriceBasis.RAW_OPEN, contentFingerprint = "placeholder",
        universeBasis = BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP,
        universeCoverageStartAtEpochMillis = 0L,
        universeCoverageEndExclusiveEpochMillis = 80L
    )
    private val dataset = BacktestDataset(
        manifest,
        listOf(
            BacktestPriceBar("asset", "listing", "EUR", 65L, 65L, d("100"), d("100")),
            BacktestPriceBar("asset", "listing", "EUR", 69L, 69L, d("110"), d("100")),
            BacktestPriceBar("asset", "listing", "EUR", 75L, 75L, d("100"), d("100")),
            BacktestPriceBar("asset", "listing", "EUR", 79L, 79L, d("100"), d("100"))
        ),
        universeMembership = listOf(BacktestUniverseMembership("membership", "asset", "listing", 0L, 80L, 0L))
    )
    private val request = BacktestRunRequest(
        runId = "wf", baseCurrency = "EUR", startAtEpochMillis = 0L, endAtEpochMillis = 79L,
        initialCash = d("1000"), intents = emptyList(), fxRates = emptyList(),
        costs = BacktestCostModel(d("0"), d("0"), d("0"), d("0")),
        maxValuationPriceAgeMillis = 20L, maxValuationFxAgeMillis = 20L,
        requirePointInTimeUniverse = true
    )
    private val config = BacktestWalkForwardConfig(
        initialTrainingDurationMillis = 40L,
        validationDurationMillis = 20L,
        testDurationMillis = 10L,
        stepDurationMillis = 10L
    )
    private fun intent(id: String, generatedAt: Long) =
        BacktestTradeIntent(id, "signal-$id", "asset", "listing", BacktestSide.BUY, d("1"), generatedAt)
    private fun foldInput(index: Int, end: Long, returnRate: String = "0.05") =
        BacktestWalkForwardFoldInput(
            foldIndex = index,
            testIntents = listOf(intent("fold-$index", if (index == 0) 61L else 71L)),
            benchmarkObservations = listOf(
                PointInTimeBenchmarkReturnObservation("index", end, end, d(returnRate))
            )
        )

    @Test
    fun executesEachOutOfSampleFoldAndComparesItsReturnWithTheAlignedBenchmark() {
        val result = BacktestWalkForwardEvaluator.evaluate(
            dataset, request, config, definition,
            listOf(foldInput(0, 69L), foldInput(1, 79L, "0.02"))
        )
        assertEquals(2, result.folds.size)
        assertEquals(0, result.folds[0].benchmarkComparison.portfolioTwr.compareTo(d("0.01")))
        assertEquals(0, result.folds[0].benchmarkComparison.benchmarkReturn.compareTo(d("0.05")))
        assertEquals(0, result.folds[0].benchmarkComparison.excessReturn.compareTo(d("-0.04")))
        assertEquals(0, result.folds[1].benchmarkComparison.benchmarkReturn.compareTo(d("0.02")))
        assertEquals(0, result.summary.meanPortfolioTwr.compareTo(d("0.005")))
        assertEquals(0, result.summary.medianPortfolioTwr.compareTo(d("0.005")))
        assertEquals(0, result.summary.meanBenchmarkReturn.compareTo(d("0.035")))
        assertEquals(0, result.summary.meanExcessReturn.compareTo(d("-0.03")))
        assertEquals(true, result.summary.testWindowsContiguous)
        assertEquals(0, result.summary.gapCount)
        assertEquals(20L, result.summary.totalOosDurationMillis)
        assertEquals(false, result.survivorshipBiasRisk)
    }

    @Test
    fun eachFoldStartsWithIndependentCashAndUsesOnlyItsTestIntents() {
        val result = BacktestWalkForwardEvaluator.evaluate(
            dataset, request, config, definition,
            listOf(foldInput(0, 69L), foldInput(1, 79L))
        )
        assertEquals(0, result.folds[0].runResult.endingCash.compareTo(d("900")))
        assertEquals(0, result.folds[1].runResult.endingCash.compareTo(d("900")))
        assertEquals(listOf("fold-0"), result.folds[0].runResult.fills.map { it.intentId })
        assertEquals(listOf("fold-1"), result.folds[1].runResult.fills.map { it.intentId })
    }

    @Test
    fun rejectsIntentsOutsideTheOutOfSampleWindowAndFutureBenchmarkObservations() {
        val invalidIntent = foldInput(0, 69L).copy(testIntents = listOf(intent("leak", 41L)))
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardEvaluator.evaluate(
                dataset, request, config, definition,
                listOf(invalidIntent, foldInput(1, 79L))
            )
        }
        val futureBenchmark = foldInput(0, 69L).copy(
            benchmarkObservations = listOf(PointInTimeBenchmarkReturnObservation("index", 69L, 70L, d("0.05")))
        )
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardEvaluator.evaluate(
                dataset, request, config, definition,
                listOf(futureBenchmark, foldInput(1, 79L))
            )
        }
    }


    @Test
    fun rejectsUniverseCoverageThatStartsAfterTheTrainingWindow() {
        val partialDataset = dataset.copy(
            manifest = manifest.copy(universeCoverageStartAtEpochMillis = 60L)
        )
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardEvaluator.evaluate(
                partialDataset, request, config, definition,
                listOf(foldInput(0, 69L), foldInput(1, 79L))
            )
        }
    }


    @Test
    fun summarizesOutOfSampleFoldsWithoutLinkingAcrossTimeGaps() {
        val gapDataset = dataset.copy(
            manifest = manifest.copy(
                capturedAtEpochMillis = 85L,
                universeCoverageEndExclusiveEpochMillis = 85L
            ),
            bars = listOf(
                BacktestPriceBar("asset", "listing", "EUR", 65L, 65L, d("100"), d("100")),
                BacktestPriceBar("asset", "listing", "EUR", 80L, 80L, d("100"), d("100"))
            ),
            universeMembership = listOf(BacktestUniverseMembership("membership", "asset", "listing", 0L, 85L, 0L))
        )
        val gapRequest = request.copy(endAtEpochMillis = 84L)
        val gapConfig = config.copy(stepDurationMillis = 15L)
        val gapInputs = listOf(
            foldInput(0, 69L),
            foldInput(1, 84L).copy(testIntents = listOf(intent("fold-1", 76L)))
        )
        val result = BacktestWalkForwardEvaluator.evaluate(
            gapDataset, gapRequest, gapConfig, definition, gapInputs
        )
        assertEquals(false, result.summary.testWindowsContiguous)
        assertEquals(1, result.summary.gapCount)
        assertEquals(20L, result.summary.totalOosDurationMillis)
    }

    @Test
    fun rejectsMissingFoldInputsAndBenchmarkComponents() {
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardEvaluator.evaluate(dataset, request, config, definition, listOf(foldInput(0, 69L)))
        }
        val missingComponent = BenchmarkDefinition(
            id = "two-part", version = "1", baseCurrency = "EUR",
            components = listOf(BenchmarkComponent("index", d("0.5")), BenchmarkComponent("bond", d("0.5")))
        )
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardEvaluator.evaluate(
                dataset, request, config, missingComponent,
                listOf(foldInput(0, 69L), foldInput(1, 79L))
            )
        }
    }
}
