package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BacktestEquityCurveTest {
    private fun d(value: String) = BigDecimal(value)
    private val manifest = BacktestDatasetManifest(
        datasetId = "equity-curve", version = "1", providerId = "provider",
        universeVersion = "static-v1", capturedAtEpochMillis = 6_000L,
        priceBasis = BacktestPriceBasis.RAW_OPEN, contentFingerprint = "placeholder"
    )
    private val request = BacktestRunRequest(
        runId = "equity-run", baseCurrency = "EUR", startAtEpochMillis = 1_000L,
        endAtEpochMillis = 4_000L, initialCash = d("1000"),
        intents = listOf(BacktestTradeIntent(
            "buy", "signal", "asset", "listing", BacktestSide.BUY, d("1"), 1_500L
        )),
        fxRates = emptyList(),
        costs = BacktestCostModel(d("0"), d("0"), d("0"), d("0")),
        maxValuationPriceAgeMillis = 2_000L,
        maxValuationFxAgeMillis = 2_000L
    )

    @Test
    fun recordsPointInTimeEquityAfterEachMarketTimestampAndAtTheRequestedEnd() {
        val dataset = BacktestDataset(
            manifest,
            listOf(
                BacktestPriceBar("asset", "listing", "EUR", 2_000L, 2_000L, d("100"), d("100")),
                BacktestPriceBar("asset", "listing", "EUR", 3_000L, 3_000L, d("110"), d("100")),
                BacktestPriceBar("asset", "listing", "EUR", 5_000L, 5_000L, d("999"), d("100"))
            )
        )
        val result = BacktestExecutionEngine.run(dataset, request)
        assertEquals(listOf(1_000L, 2_000L, 3_000L, 4_000L),
            result.equityCurve.map { it.timestampEpochMillis })
        assertEquals(0, result.equityCurve[0].equityBase.compareTo(d("1000")))
        assertEquals(0, result.equityCurve[1].equityBase.compareTo(d("1000")))
        assertEquals(0, result.equityCurve[2].equityBase.compareTo(d("1010")))
        assertEquals(0, result.equityCurve[3].equityBase.compareTo(d("1010")))
        assertEquals(0, result.equityCurve.last().equityBase.compareTo(result.endingEquityBase))
        assertEquals(0, result.equityCurve[2].cashBase.compareTo(d("900")))
        assertEquals(0, result.equityCurve[2].marketValueBase.compareTo(d("110")))
        assertTrue(result.equityCurve.zipWithNext().all { (a, b) ->
            b.timestampEpochMillis > a.timestampEpochMillis
        })
    }

    @Test
    fun doesNotCreateDuplicateEquityPointsForMultipleListingsAtTheSameTimestamp() {
        val dataset = BacktestDataset(
            manifest,
            listOf(
                BacktestPriceBar("asset-a", "listing-a", "EUR", 2_000L, 2_000L, d("10"), d("100")),
                BacktestPriceBar("asset-b", "listing-b", "EUR", 2_000L, 2_000L, d("20"), d("100"))
            )
        )
        val result = BacktestExecutionEngine.run(dataset, request.copy(intents = emptyList()))
        assertEquals(1, result.equityCurve.count { it.timestampEpochMillis == 2_000L })
    }

    @Test
    fun includesUnpaidDividendReceivablesInEquityButNotInCashSnapshots() {
        val dataset = BacktestDataset(
            manifest,
            listOf(
                BacktestPriceBar("asset", "listing", "EUR", 2_000L, 2_000L, d("100"), d("100")),
                BacktestPriceBar("asset", "listing", "EUR", 3_000L, 3_000L, d("55"), d("100"))
            ),
            corporateActions = listOf(
                BacktestCashDividend("dividend", "asset", "listing", "EUR", 3_000L, 2_900L, 5_000L, d("1"))
            )
        )
        val result = BacktestExecutionEngine.run(dataset, request.copy(
            intents = listOf(BacktestTradeIntent(
                "buy", "signal", "asset", "listing", BacktestSide.BUY, d("2"), 1_500L
            ))
        ))
        val exDatePoint = result.equityCurve.single { it.timestampEpochMillis == 3_000L }
        assertEquals(0, exDatePoint.cashBase.compareTo(d("800")))
        assertEquals(0, exDatePoint.dividendReceivablesBase.compareTo(d("2")))
        assertEquals(0, exDatePoint.equityBase.compareTo(d("912")))
    }
}
