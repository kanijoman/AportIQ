package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestDelistingSettlementTest {
    private fun d(value: String) = BigDecimal(value)
    private val manifest = BacktestDatasetManifest(
        datasetId = "delisting", version = "1", providerId = "provider",
        universeVersion = "history-v1", capturedAtEpochMillis = 5_000L,
        priceBasis = BacktestPriceBasis.RAW_OPEN, contentFingerprint = "placeholder",
        universeBasis = BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP,
        universeCoverageStartAtEpochMillis = 1_000L,
        universeCoverageEndExclusiveEpochMillis = 5_000L
    )
    private fun bars() = listOf(
        BacktestPriceBar("asset", "listing", "EUR", 2_000L, 2_000L, d("100"), d("100")),
        BacktestPriceBar("asset", "listing", "EUR", 3_000L, 3_000L, d("10"), d("100"))
    )
    private val membership = BacktestUniverseMembership(
        "membership", "asset", "listing", 1_000L, 2_500L, 900L
    )
    private fun request(intents: List<BacktestTradeIntent>, fx: List<BacktestFxRate> = emptyList()) =
        BacktestRunRequest(
            runId = "delisting-run", baseCurrency = "EUR", startAtEpochMillis = 1_000L,
            endAtEpochMillis = 4_000L, initialCash = d("1000"), intents = intents,
            fxRates = fx, costs = BacktestCostModel(d("0"), d("0"), d("0"), d("0")),
            maxValuationPriceAgeMillis = 2_000L, maxValuationFxAgeMillis = 2_000L,
            maxCorporateActionFxAgeMillis = 500L, requirePointInTimeUniverse = true
        )
    private fun intent(id: String, generatedAt: Long) =
        BacktestTradeIntent(id, "signal-$id", "asset", "listing", BacktestSide.BUY, d("1"), generatedAt)

    @Test
    fun delistingSettlesOpenPositionAtDeclaredPriceAndRealizesTheLoss() {
        val dataset = BacktestDataset(
            manifest, bars(),
            corporateActions = listOf(
                BacktestDelistingSettlement("delist", "asset", "listing", "EUR", 2_500L, 2_400L, d("25"))
            ),
            universeMembership = listOf(membership)
        )
        val result = BacktestExecutionEngine.run(dataset, request(listOf(intent("buy", 1_500L))))
        assertTrue(result.openPositions.isEmpty())
        assertEquals(0, result.endingCash.compareTo(d("925")))
        assertEquals(0, result.realizedPnlBase.compareTo(d("-75")))
        assertEquals(1, result.corporateActionEffects.size)
        assertEquals(0, result.corporateActionEffects.single().settlementProceedsBase.compareTo(d("25")))
    }

    @Test
    fun pendingOrdersDoNotExecuteAfterTheListingHasBeenDelisted() {
        val dataset = BacktestDataset(
            manifest,
            listOf(BacktestPriceBar("asset", "listing", "EUR", 3_000L, 3_000L, d("10"), d("100"))),
            corporateActions = listOf(
                BacktestDelistingSettlement("delist", "asset", "listing", "EUR", 2_500L, 2_400L, d("25"))
            ),
            universeMembership = listOf(membership)
        )
        val result = BacktestExecutionEngine.run(dataset, request(listOf(intent("late-buy", 1_500L))))
        assertTrue(result.fills.isEmpty())
        assertEquals(listOf("late-buy"), result.unfilledIntentIds)
    }

    @Test
    fun delistingSettlementRequiresPointInTimeFxForForeignCurrencyPositions() {
        val usdManifest = manifest.copy(universeVersion = "history-usd")
        val dataset = BacktestDataset(
            usdManifest, bars(),
            corporateActions = listOf(
                BacktestDelistingSettlement("delist", "asset", "listing", "EUR", 2_500L, 2_400L, d("25"))
            ),
            universeMembership = listOf(membership)
        )
        val fxAtFill = BacktestFxRate("USD", "EUR", d("1.1"), 1_900L, 1_900L)
        val fxAtDelisting = BacktestFxRate("USD", "EUR", d("1.2"), 2_400L, 2_400L)
        val result = BacktestExecutionEngine.run(
            dataset, request(listOf(intent("buy", 1_500L)), listOf(fxAtFill, fxAtDelisting)).copy(baseCurrency = "USD")
        )
        assertEquals(0, result.endingCash.compareTo(d("910")))
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset, request(listOf(intent("buy", 1_500L)), listOf(fxAtFill)).copy(baseCurrency = "USD"))
        }
    }
}
