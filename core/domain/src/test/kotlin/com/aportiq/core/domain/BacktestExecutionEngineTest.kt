package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestExecutionEngineTest {
    private fun d(value: String) = BigDecimal(value)

    private val manifest = BacktestDatasetManifest(
        datasetId = "daily-us-2026",
        version = "3",
        providerId = "provider:test",
        universeVersion = "us-large-cap-2026-01",
        capturedAtEpochMillis = 3_000L,
        priceBasis = BacktestPriceBasis.RAW_OPEN,
        contentFingerprint = "sha256:dataset-v3"
    )

    private val dataset = BacktestDataset(
        manifest = manifest,
        bars = listOf(BacktestPriceBar("instrument-1", "listing-1", "USD",
            2_000L, 2_000L, d("100"), d("1000")))
    )

    private val request = BacktestRunRequest(
        runId = "run-1",
        baseCurrency = "EUR",
        startAtEpochMillis = 1_000L,
        endAtEpochMillis = 3_000L,
        initialCash = d("1000"),
        intents = listOf(BacktestTradeIntent("intent-1", "signal-1", "instrument-1",
            "listing-1", BacktestSide.BUY, d("2"), 1_500L)),
        fxRates = listOf(BacktestFxRate("EUR", "USD", d("0.9"), 1_900L, 1_900L)),
        costs = BacktestCostModel(d("1"), d("0.01"), d("100"), d("50"))
    )

    @Test
    fun fillsOnlyAtTheFirstSubsequentTradableBarAndIncludesCostsAndFx() {
        val result = BacktestExecutionEngine.run(dataset, request)
        assertEquals(1, result.fills.size)
        val fill = result.fills.single()
        assertEquals(2_000L, fill.filledAtEpochMillis)
        assertEquals(0, fill.executionPrice.compareTo(d("101.00")))
        assertEquals(0, fill.fxRate.compareTo(d("0.9")))
        assertEquals(0, fill.grossValueBase.compareTo(d("181.800")))
        assertEquals(0, fill.totalCostsBase.compareTo(d("4.618000")))
        assertEquals(0, result.endingCash.compareTo(d("814.582000")))
        assertEquals("sha256:dataset-v3", result.datasetFingerprint)
    }

    @Test
    fun rejectsBarsWhosePriceWasNotAvailableAtTheClaimedExecutionTime() {
        val unavailable = dataset.copy(bars = listOf(
            dataset.bars.single().copy(availableAtEpochMillis = 2_001L)))
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(unavailable, request)
        }
    }

    @Test
    fun rejectsFutureFxAndDoesNotUseItToConvertAnEarlierFill() {
        val futureFx = request.copy(fxRates = listOf(
            BacktestFxRate("EUR", "USD", d("0.9"), 2_001L, 2_001L)))
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset, futureFx)
        }
    }

    @Test
    fun rejectsDuplicateIntentIdsAndMissingFxRatherThanAssumingParity() {
        val duplicate = request.copy(intents = request.intents + request.intents.single())
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset, duplicate)
        }
        val missingFx = request.copy(fxRates = emptyList())
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset, missingFx)
        }
    }

    @Test
    fun producesTheSameResultForTheSameFrozenDatasetAndRunRequest() {
        assertEquals(BacktestExecutionEngine.run(dataset, request),
            BacktestExecutionEngine.run(dataset, request))
    }
}
