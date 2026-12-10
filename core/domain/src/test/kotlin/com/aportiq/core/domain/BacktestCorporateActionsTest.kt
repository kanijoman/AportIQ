package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestCorporateActionsTest {
    private fun d(value: String) = BigDecimal(value)

    private val manifest = BacktestDatasetManifest(
        "corporate-actions", "1", "provider", "universe-v1", 1_000L,
        BacktestPriceBasis.RAW_OPEN, "placeholder"
    )

    private fun bars() = listOf(
        BacktestPriceBar("asset", "listing", "EUR", 2_000L, 2_000L, d("100"), d("100")),
        BacktestPriceBar("asset", "listing", "EUR", 3_000L, 3_000L, d("55"), d("100"))
    )

    private fun request(
        intents: List<BacktestTradeIntent>,
        baseCurrency: String = "EUR",
        fxRates: List<BacktestFxRate> = emptyList(),
        maxCorporateActionFxAgeMillis: Long = 1_000L
    ) = BacktestRunRequest(
        runId = "corporate-actions-run",
        baseCurrency = baseCurrency,
        startAtEpochMillis = 1_000L,
        endAtEpochMillis = 4_000L,
        initialCash = d("1000"),
        intents = intents,
        fxRates = fxRates,
        costs = BacktestCostModel(d("0"), d("0"), d("0"), d("0")),
        maxValuationPriceAgeMillis = 2_000L,
        maxValuationFxAgeMillis = 2_000L,
        maxCorporateActionFxAgeMillis = maxCorporateActionFxAgeMillis
    )

    private fun intent(id: String, side: BacktestSide, quantity: String, generatedAt: Long) =
        BacktestTradeIntent(id, "signal-$id", "asset", "listing", side, d(quantity), generatedAt)

    @Test
    fun appliesSplitAndDividendToHeldPositionAndIncludesDividendInEquity() {
        val dataset = BacktestDataset(
            manifest,
            bars(),
            listOf(
                BacktestStockSplit("split-1", "asset", "listing", "EUR", 2_500L, 2_400L, d("2")),
                BacktestCashDividend("dividend-1", "asset", "listing", "EUR", 3_000L, 2_900L, 3_500L, d("1"))
            )
        )
        val result = BacktestExecutionEngine.run(
            dataset,
            request(listOf(intent("buy", BacktestSide.BUY, "2", 1_500L)))
        )

        assertEquals(0, result.openPositions.single().quantity.compareTo(d("4")))
        assertEquals(0, result.openPositions.single().costBasisBase.compareTo(d("200")))
        assertEquals(0, result.endingCash.compareTo(d("804")))
        assertEquals(0, result.positionValuations.single().marketValueBase.compareTo(d("220")))
        assertEquals(0, result.endingEquityBase.compareTo(d("1024")))
        assertEquals(0, result.totalPnlBase.compareTo(d("24")))
        assertEquals(2, result.corporateActionEffects.size)
        assertEquals(0, result.corporateActionEffects.last().dividendReceivableBase.compareTo(d("4")))
        assertEquals(3_500L, result.corporateActionEffects.last().payableAtEpochMillis)
        assertEquals(0, result.dividendReceivablesBase.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun adjustsPreSplitPendingOrderQuantityIntoPostSplitListingUnits() {
        val dataset = BacktestDataset(
            manifest,
            bars(),
            listOf(BacktestStockSplit("split-1", "asset", "listing", "EUR", 2_500L, 2_400L, d("2")))
        )
        val result = BacktestExecutionEngine.run(
            dataset,
            request(listOf(
                intent("buy", BacktestSide.BUY, "2", 1_500L),
                intent("sell", BacktestSide.SELL, "1", 2_200L)
            ))
        )

        assertEquals(0, result.fills.last().quantity.compareTo(d("2")))
        assertEquals(0, result.openPositions.single().quantity.compareTo(d("2")))
    }


    @Test
    fun keepsDividendAsReceivableUntilPaymentDateAndIncludesItInClosingEquity() {
        val dataset = BacktestDataset(
            manifest,
            bars(),
            listOf(BacktestCashDividend("unpaid-dividend", "asset", "listing", "EUR", 3_000L, 2_900L, 5_000L, d("1")))
        )
        val result = BacktestExecutionEngine.run(
            dataset,
            request(listOf(intent("buy", BacktestSide.BUY, "2", 1_500L)))
        )

        assertEquals(0, result.endingCash.compareTo(d("800")))
        assertEquals(0, result.dividendReceivablesBase.compareTo(d("2")))
        assertEquals(0, result.endingEquityBase.compareTo(d("912")))
    }

    @Test
    fun doesNotAllowAnUnpaidDividendReceivableToFundAnOrderBeforePaymentDate() {
        val dataset = BacktestDataset(
            manifest,
            bars(),
            listOf(BacktestCashDividend("unpaid-dividend", "asset", "listing", "EUR", 3_000L, 2_900L, 3_500L, d("1")))
        )
        val underfunded = request(listOf(
            intent("opening-buy", BacktestSide.BUY, "1", 1_500L),
            intent("premature-reinvestment", BacktestSide.BUY, "1", 2_500L)
        )).copy(initialCash = d("154"))
        val result = BacktestExecutionEngine.run(dataset, underfunded)
        assertEquals(
            listOf(BacktestRejectedIntent("premature-reinvestment", BacktestRejectionReason.INSUFFICIENT_CASH)),
            result.rejectedIntents
        )
        assertEquals(listOf("opening-buy"), result.fills.map { it.intentId })
    }

    @Test
    fun rejectsCorporateActionThatWasNotAvailableByItsEffectiveTime() {
        val dataset = BacktestDataset(
            manifest,
            bars(),
            listOf(BacktestCashDividend("late", "asset", "listing", "EUR", 2_500L, 2_501L, 2_500L, d("1")))
        )
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset, request(listOf(intent("buy", BacktestSide.BUY, "1", 1_500L))))
        }
    }

    @Test
    fun convertsDividendUsingOnlyFreshPointInTimeFxAndFailsClosedWhenMissing() {
        val dataset = BacktestDataset(
            manifest,
            bars(),
            listOf(BacktestCashDividend("dividend-1", "asset", "listing", "EUR", 3_000L, 2_900L, 3_500L, d("1")))
        )
        val intents = listOf(intent("buy", BacktestSide.BUY, "2", 1_500L))
        val fillFx = BacktestFxRate("EUR", "USD", d("1.1"), 1_900L, 1_900L)
        val dividendFx = BacktestFxRate("EUR", "USD", d("1.1"), 2_500L, 2_500L)
        val result = BacktestExecutionEngine.run(dataset, request(intents, "USD", listOf(fillFx, dividendFx), 500L))
        assertEquals(0, result.endingCash.compareTo(d("782.2")))

        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset, request(intents, "USD", listOf(fillFx), 500L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset, request(intents, "USD", listOf(
                fillFx, dividendFx.copy(observedAtEpochMillis = 2_000L, availableAtEpochMillis = 2_000L)
            ), 100L))
        }
    }

    @Test
    fun datasetFingerprintIncludesCorporateActionsAndIsIndependentOfActionOrder() {
        val first = BacktestDataset(manifest, bars(), listOf(
            BacktestStockSplit("split", "asset", "listing", "EUR", 2_500L, 2_400L, d("2")),
            BacktestCashDividend("dividend", "asset", "listing", "EUR", 3_000L, 2_900L, 3_500L, d("1"))
        ))
        val reordered = first.copy(corporateActions = first.corporateActions.reversed())
        assertEquals(BacktestDatasetIntegrity.fingerprint(first), BacktestDatasetIntegrity.fingerprint(reordered))
        val changed = first.copy(corporateActions = first.corporateActions.map {
            if (it.actionId == "dividend") (it as BacktestCashDividend).copy(amountPerShare = d("2")) else it
        })
        org.junit.Assert.assertNotEquals(
            BacktestDatasetIntegrity.fingerprint(first),
            BacktestDatasetIntegrity.fingerprint(changed)
        )
        val changedPaymentDate = first.copy(corporateActions = first.corporateActions.map {
            if (it.actionId == "dividend") (it as BacktestCashDividend).copy(payableAtEpochMillis = 3_600L) else it
        })
        org.junit.Assert.assertNotEquals(
            BacktestDatasetIntegrity.fingerprint(first),
            BacktestDatasetIntegrity.fingerprint(changedPaymentDate)
        )
    }
}
