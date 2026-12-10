package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestExecutionEngineTest {
    private fun d(value: String) = BigDecimal(value)
    private val manifest = BacktestDatasetManifest("daily-us-2026", "3", "provider:test",
        "us-large-cap-2026-01", 3_000L, BacktestPriceBasis.RAW_OPEN, "sha256:dataset-v3")
    private val dataset = BacktestDataset(manifest, listOf(
        BacktestPriceBar("instrument-1", "listing-1", "USD", 2_000L, 2_000L, d("100"), d("1000"))))
    private val request = BacktestRunRequest(
        "run-1", "EUR", 1_000L, 3_000L, d("1000"),
        listOf(BacktestTradeIntent("intent-1", "signal-1", "instrument-1", "listing-1",
            BacktestSide.BUY, d("2"), 1_500L)),
        listOf(BacktestFxRate("USD", "EUR", d("0.9"), 1_900L, 1_900L)),
        BacktestCostModel(d("1"), d("0.01"), d("100"), d("50")),
        maxValuationPriceAgeMillis = 86_400_000L,
        maxValuationFxAgeMillis = 86_400_000L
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
        assertEquals(0, result.endingCash.compareTo(d("815.382000")))
        assertEquals("sha256:dataset-v3", result.datasetFingerprint)
    }

    @Test
    fun ratesAreConvertedInTheDirectionTheyStateRegression() {
        // ECB convention: 1 EUR = 1.25 USD, so 1 USD = 0.8 EUR.
        val quoted = request.copy(fxRates = listOf(BacktestFxRate("EUR", "USD", d("1.25"), 1_900L, 1_900L)))
        val inverse = request.copy(fxRates = listOf(BacktestFxRate("USD", "EUR", d("0.8"), 1_900L, 1_900L)))

        listOf(quoted, inverse).forEach { run ->
            val fill = BacktestExecutionEngine.run(dataset, run).fills.single()
            assertEquals(0, fill.fxRate.compareTo(d("0.8")))
            assertEquals(0, fill.grossValueBase.compareTo(d("161.600")))
        }
    }

    @Test
    fun rejectsBarsWhosePriceWasNotAvailableAtTheClaimedExecutionTime() {
        val unavailable = dataset.copy(bars = listOf(dataset.bars.single().copy(availableAtEpochMillis = 2_001L)))
        assertThrows(IllegalArgumentException::class.java) { BacktestExecutionEngine.run(unavailable, request) }
    }

    @Test
    fun rejectsFutureFxAndDoesNotUseItToConvertAnEarlierFill() {
        val futureFx = request.copy(fxRates = listOf(BacktestFxRate("USD", "EUR", d("0.9"), 2_001L, 2_001L)))
        assertThrows(IllegalArgumentException::class.java) { BacktestExecutionEngine.run(dataset, futureFx) }
    }

    @Test
    fun rejectsDuplicateIntentIdsAndMissingFxRatherThanAssumingParity() {
        val duplicate = request.copy(intents = request.intents + request.intents.single())
        assertThrows(IllegalArgumentException::class.java) { BacktestExecutionEngine.run(dataset, duplicate) }
        val missingFx = request.copy(fxRates = emptyList())
        assertThrows(IllegalArgumentException::class.java) { BacktestExecutionEngine.run(dataset, missingFx) }
    }

    @Test
    fun capsFillsAtSharedBarLiquidityAndReportsTheUnfilledRemainder() {
        val limitedDataset = dataset.copy(bars = listOf(dataset.bars.single().copy(availableQuantity = d("1"))))
        val noCostRequest = request.copy(
            costs = BacktestCostModel(d("0"), d("0"), d("0"), d("0")),
            intents = listOf(
                request.intents.single().copy(intentId = "intent-a", quantity = d("0.75")),
                request.intents.single().copy(intentId = "intent-b", quantity = d("0.75"))
            )
        )
        val result = BacktestExecutionEngine.run(limitedDataset, noCostRequest)
        assertEquals(listOf(d("0.75"), d("0.25")), result.fills.map { it.quantity })
        assertEquals(listOf("intent-b"), result.partialIntentIds)
        assertEquals(emptyList<String>(), result.unfilledIntentIds)
    }

    @Test
    fun producesTheSameResultForTheSameFrozenDatasetAndRunRequest() {
        assertEquals(BacktestExecutionEngine.run(dataset, request), BacktestExecutionEngine.run(dataset, request))
    }

    private val noCosts = BacktestCostModel(d("0"), d("0"), d("0"), d("0"))

    @Test
    fun aSellLargerThanThePositionIsRejectedWithoutAbortingOrConsumingLiquidityRegression() {
        val oneUnitBar = dataset.copy(bars = listOf(dataset.bars.single().copy(availableQuantity = d("1"))))
        val sell = request.intents.single().copy(intentId = "a-sell", side = BacktestSide.SELL, quantity = d("1"))
        val buy = request.intents.single().copy(intentId = "b-buy", quantity = d("1"))

        val result = BacktestExecutionEngine.run(oneUnitBar, request.copy(costs = noCosts, intents = listOf(sell, buy)))

        assertEquals(
            listOf(BacktestRejectedIntent("a-sell", BacktestRejectionReason.INSUFFICIENT_POSITION)),
            result.rejectedIntents
        )
        assertEquals(listOf("b-buy"), result.fills.map { it.intentId })
        assertEquals(emptyList<String>(), result.partialIntentIds)
        assertEquals(emptyList<String>(), result.unfilledIntentIds)
    }

    @Test
    fun aBuyWithoutEnoughCashIsRejectedInsteadOfAbortingTheRunRegression() {
        val tooBig = request.intents.single().copy(intentId = "big", quantity = d("100"))
        val small = request.intents.single().copy(intentId = "small", quantity = d("1"))

        val result = BacktestExecutionEngine.run(dataset, request.copy(intents = listOf(tooBig, small)))

        assertEquals(
            listOf(BacktestRejectedIntent("big", BacktestRejectionReason.INSUFFICIENT_CASH)),
            result.rejectedIntents
        )
        assertEquals(listOf("small"), result.fills.map { it.intentId })
    }

    @Test
    fun equityCurvePointsWithoutAFreshValuationAreMarkedAsGapsRegression() {
        val other = BacktestPriceBar("instrument-2", "listing-2", "USD", 2_600L, 2_600L, d("50"), d("1000"))
        val later = dataset.bars.single().copy(openAtEpochMillis = 2_900L, availableAtEpochMillis = 2_900L)
        val withGap = dataset.copy(bars = dataset.bars + other + later)

        val result = BacktestExecutionEngine.run(
            withGap, request.copy(endAtEpochMillis = 3_000L, maxValuationPriceAgeMillis = 500L)
        )

        assertEquals(listOf(2_600L), result.equityCurveGapAtEpochMillis)
        assertEquals(false, result.equityCurve.any { it.timestampEpochMillis == 2_600L })
    }
}
