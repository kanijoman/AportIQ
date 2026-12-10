package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestPositionAccountingTest {
    private fun d(value: String) = BigDecimal(value)

    private val manifest = BacktestDatasetManifest(
        "dataset", "1", "provider", "universe-v1", 1_000L,
        BacktestPriceBasis.RAW_OPEN, "sha256:positions"
    )

    private fun dataset() = BacktestDataset(manifest, listOf(
        BacktestPriceBar("asset", "listing", "EUR", 2_000L, 2_000L, d("100"), d("100")),
        BacktestPriceBar("asset", "listing", "EUR", 3_000L, 3_000L, d("110"), d("100"))
    ))

    private fun intent(id: String, side: BacktestSide, quantity: String, generatedAt: Long) =
        BacktestTradeIntent(id, "signal-$id", "asset", "listing", side, d(quantity), generatedAt)

    private fun request(intents: List<BacktestTradeIntent>) = BacktestRunRequest(
        "run-position", "EUR", 1_000L, 4_000L, d("1000"),
        intents, emptyList(), BacktestCostModel(d("0"), d("0"), d("0"), d("0")),
        maxValuationPriceAgeMillis = 2_000L,
        maxValuationFxAgeMillis = 2_000L
    )

    @Test
    fun rejectsSellOrdersThatExceedThePositionAvailableAtExecutionTimeWithoutAbortingTheRun() {
        val request = request(listOf(
            intent("buy", BacktestSide.BUY, "1", 1_500L),
            intent("oversell", BacktestSide.SELL, "2", 2_500L)
        ))
        val constrainedLiquidity = dataset().copy(
            bars = dataset().bars.mapIndexed { index, bar ->
                if (index == 1) bar.copy(availableQuantity = d("0.5")) else bar
            }
        )
        val result = BacktestExecutionEngine.run(constrainedLiquidity, request)
        assertEquals(
            listOf(BacktestRejectedIntent("oversell", BacktestRejectionReason.INSUFFICIENT_POSITION)),
            result.rejectedIntents
        )
        assertEquals(listOf("buy"), result.fills.map { it.intentId })
    }

    @Test
    fun tracksRemainingPositionCostBasisAndRealizedProfitAfterPartialSale() {
        val result = BacktestExecutionEngine.run(dataset(), request(listOf(
            intent("buy", BacktestSide.BUY, "2", 1_500L),
            intent("sell", BacktestSide.SELL, "1", 2_500L)
        )))

        assertEquals(1, result.openPositions.size)
        assertEquals(0, result.openPositions.single().quantity.compareTo(d("1")))
        assertEquals(0, result.openPositions.single().costBasisBase.compareTo(d("100")))
        assertEquals(0, result.realizedPnlBase.compareTo(d("10")))
        assertEquals(0, result.endingCash.compareTo(d("910")))
    }

    @Test
    fun removesPositionWhenAllUnitsAreSold() {
        val result = BacktestExecutionEngine.run(dataset(), request(listOf(
            intent("buy", BacktestSide.BUY, "2", 1_500L),
            intent("sell", BacktestSide.SELL, "2", 2_500L)
        )))
        assertEquals(emptyList<BacktestPosition>(), result.openPositions)
    }

    @Test
    fun marksOpenPositionsToTheLastPointInTimePriceAndReconcilesPortfolioEquity() {
        val result = BacktestExecutionEngine.run(dataset(), request(listOf(
            intent("buy", BacktestSide.BUY, "2", 1_500L)
        )).copy(maxValuationPriceAgeMillis = 2_000L))
        assertEquals(1, result.positionValuations.size)
        assertEquals(0, result.positionValuations.single().marketValueBase.compareTo(d("220")))
        assertEquals(0, result.unrealizedPnlBase.compareTo(d("20")))
        assertEquals(0, result.endingEquityBase.compareTo(d("1020")))
        assertEquals(0, result.totalPnlBase.compareTo(d("20")))
        assertEquals(0, result.endingEquityBase.compareTo(result.endingCash.add(result.positionValuations.single().marketValueBase)))
    }

    @Test
    fun rejectsStaleMarketPricesInsteadOfReportingAnUnqualifiedEquityValue() {
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset(), request(listOf(intent("buy", BacktestSide.BUY, "1", 1_500L)))
                .copy(maxValuationPriceAgeMillis = 100L))
        }
    }


    @Test
    fun rejectsStaleFxInsteadOfReportingAnUnqualifiedEquityValue() {
        val fx = BacktestFxRate("EUR", "USD", d("0.9"), 1_000L, 1_000L)
        val usdRequest = request(listOf(intent("buy", BacktestSide.BUY, "1", 1_500L)))
            .copy(baseCurrency = "USD", fxRates = listOf(fx), maxValuationFxAgeMillis = 100L)
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset(), usdRequest)
        }
    }

    @Test
    fun convertsClosingMarketValueUsingTheLatestAvailablePointInTimeFxRate() {
        val usdRequest = request(listOf(intent("buy", BacktestSide.BUY, "1", 1_500L)))
            .copy(baseCurrency = "USD", fxRates = listOf(
                BacktestFxRate("EUR", "USD", d("0.9"), 1_000L, 1_000L),
                BacktestFxRate("EUR", "USD", d("0.9"), 3_900L, 3_900L)
            ), maxValuationFxAgeMillis = 500L)
        val result = BacktestExecutionEngine.run(dataset(), usdRequest)
        assertEquals(0, result.positionValuations.single().marketValueBase.compareTo(d("99")))
    }

}
