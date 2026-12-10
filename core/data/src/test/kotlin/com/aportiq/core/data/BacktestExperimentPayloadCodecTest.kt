package com.aportiq.core.data

import com.aportiq.core.domain.BacktestCostModel
import com.aportiq.core.domain.BacktestCorporateActionEffect
import com.aportiq.core.domain.BacktestCorporateActionType
import com.aportiq.core.domain.BacktestFxRate
import com.aportiq.core.domain.BacktestFill
import com.aportiq.core.domain.BacktestEquityPoint
import com.aportiq.core.domain.BacktestPosition
import com.aportiq.core.domain.BacktestRejectedIntent
import com.aportiq.core.domain.BacktestRejectionReason
import com.aportiq.core.domain.BacktestRunRequest
import com.aportiq.core.domain.BacktestRunResult
import com.aportiq.core.domain.BacktestSide
import com.aportiq.core.domain.BacktestTradeIntent
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class BacktestExperimentPayloadCodecTest {
    @Test fun requestEncodingIsStableAcrossInputOrderAndDecimalScale() {
        val first = request(
            cash = "100.00",
            intents = listOf(intent("b", "2.0"), intent("a", "1.00")),
            fx = listOf(fx("EUR", "1.10"), fx("GBP", "1.25"))
        )
        val reordered = request(
            cash = "100",
            intents = listOf(intent("a", "1"), intent("b", "2.00")),
            fx = listOf(fx("GBP", "1.250"), fx("EUR", "1.1000"))
        )
        assertEquals(
            BacktestExperimentPayloadCodec.encodeRequest(first),
            BacktestExperimentPayloadCodec.encodeRequest(reordered)
        )
    }

    @Test fun requestEncodingPersistsExplicitCorporateActionFxFreshnessLimit() {
        val encoded = BacktestExperimentPayloadCodec.encodeRequest(
            request("100", listOf(intent("a", "1")), emptyList()).copy(requirePointInTimeUniverse = true)
        )
        assertEquals(true, encoded.startsWith("aportiq-backtest-request-v4\n"))
        assertEquals(true, encoded.contains("86400000"))
        assertEquals(true, encoded.contains("true"))
    }

    @Test fun resultEncodingPersistsRealizedPnlAndOpenPositionCostBasis() {
        val result = BacktestRunResult(
            runId = "run-2",
            datasetFingerprint = "sha256:dataset",
            fills = emptyList<BacktestFill>(),
            unfilledIntentIds = emptyList(),
            endingCash = BigDecimal("900.00"),
            totalCostsBase = BigDecimal("2.00"),
            openPositions = listOf(
                BacktestPosition("instrument", "listing", BigDecimal("3.0"), BigDecimal("302.50"))
            ),
            realizedPnlBase = BigDecimal("12.50"),
            endingEquityBase = BigDecimal("1202.5"),
            equityCurve = listOf(
                BacktestEquityPoint(
                    timestampEpochMillis = 100L,
                    cashBase = BigDecimal("900"),
                    marketValueBase = BigDecimal("302.5"),
                    dividendReceivablesBase = BigDecimal.ZERO,
                    equityBase = BigDecimal("1202.5"),
                    realizedPnlBase = BigDecimal("12.5"),
                    unrealizedPnlBase = BigDecimal.ZERO
                ),
                BacktestEquityPoint(
                    timestampEpochMillis = 200L,
                    cashBase = BigDecimal("900"),
                    marketValueBase = BigDecimal("300"),
                    dividendReceivablesBase = BigDecimal.ZERO,
                    equityBase = BigDecimal("1200"),
                    realizedPnlBase = BigDecimal("12.5"),
                    unrealizedPnlBase = BigDecimal("-2.5"),
                    sourceTimestampEpochMillis = 100L,
                    carriedForward = true
                )
            )
        )

        val encoded = BacktestExperimentPayloadCodec.encodeResult(result)
        assertEquals(true, encoded.startsWith("aportiq-backtest-result-v8\n"))
        assertEquals(true, encoded.contains("position"))
        assertEquals(true, encoded.contains("12.5"))
        assertEquals(true, encoded.contains("302.5"))
        assertEquals(true, encoded.contains("equity"))
        assertEquals(true, encoded.contains("1202.5"))
        assertEquals(true, encoded.contains("200"))
        assertEquals(true, encoded.contains("true"))
    }


    @Test fun resultEncodingPersistsPartialRejectedAndCurveGapMarkersRegression() {
        val plain = BacktestRunResult(
            runId = "run-3", datasetFingerprint = "sha256:dataset", fills = emptyList<BacktestFill>(),
            unfilledIntentIds = emptyList(), endingCash = BigDecimal("1000"), totalCostsBase = BigDecimal.ZERO,
            openPositions = emptyList(), realizedPnlBase = BigDecimal.ZERO
        )
        val marked = plain.copy(
            partialIntentIds = listOf("partial-1"),
            rejectedIntents = listOf(BacktestRejectedIntent("rejected-1", BacktestRejectionReason.INSUFFICIENT_CASH)),
            equityCurveGapAtEpochMillis = listOf(2_600L)
        )

        val encoded = BacktestExperimentPayloadCodec.encodeResult(marked)

        assertEquals(true, encoded.contains("partial-1"))
        assertEquals(true, encoded.contains("rejected-1") && encoded.contains("INSUFFICIENT_CASH"))
        assertEquals(true, encoded.contains("2600"))
        assertEquals(false, BacktestExperimentPayloadCodec.encodeResult(plain) == encoded)
    }

    @Test fun resultEncodingPersistsCorporateActionEffects() {
        val result = BacktestRunResult(
            runId = "run-actions",
            datasetFingerprint = "sha256:actions",
            fills = emptyList(),
            unfilledIntentIds = emptyList(),
            endingCash = BigDecimal("104"),
            totalCostsBase = BigDecimal.ZERO,
            openPositions = emptyList(),
            realizedPnlBase = BigDecimal.ZERO,
            endingEquityBase = BigDecimal("108"),
            totalPnlBase = BigDecimal("8"),
            dividendReceivablesBase = BigDecimal("4"),
            universeBasis = com.aportiq.core.domain.BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP,
            survivorshipBiasRisk = false,
            corporateActionEffects = listOf(
                BacktestCorporateActionEffect(
                    actionId = "dividend-1",
                    actionType = BacktestCorporateActionType.CASH_DIVIDEND,
                    instrumentId = "asset",
                    listingId = "listing",
                    currency = "EUR",
                    effectiveAtEpochMillis = 3000L,
                    affectedQuantity = BigDecimal("4"),
                    dividendReceivableBase = BigDecimal("4"),
                    payableAtEpochMillis = 5000L
                ),
                BacktestCorporateActionEffect(
                    actionId = "delist-1",
                    actionType = BacktestCorporateActionType.DELISTING_SETTLEMENT,
                    instrumentId = "asset",
                    listingId = "listing",
                    currency = "EUR",
                    effectiveAtEpochMillis = 6000L,
                    affectedQuantity = BigDecimal("2"),
                    settlementPrice = BigDecimal("25"),
                    settlementProceedsBase = BigDecimal("50")
                )
            )
        )
        val encoded = BacktestExperimentPayloadCodec.encodeResult(result)
        assertEquals(true, encoded.startsWith("aportiq-backtest-result-v8\n"))
        assertEquals(true, encoded.contains("corporate-action"))
        assertEquals(true, encoded.contains("dividend-1"))
        assertEquals(true, encoded.contains("5000"))
        assertEquals(true, encoded.contains("4"))
        assertEquals(true, encoded.contains("delist-1"))
        assertEquals(true, encoded.contains("POINT_IN_TIME_MEMBERSHIP"))
        assertEquals(true, encoded.contains("false"))
        assertEquals(true, encoded.contains("25"))
        assertEquals(true, encoded.contains("50"))
    }

    private fun request(cash: String, intents: List<BacktestTradeIntent>, fx: List<BacktestFxRate>) =
        BacktestRunRequest(
            runId = "run-1", baseCurrency = "USD", startAtEpochMillis = 1L, endAtEpochMillis = 100L,
            initialCash = BigDecimal(cash), intents = intents, fxRates = fx,
            costs = BacktestCostModel(BigDecimal("1.00"), BigDecimal("0.01"),
                BigDecimal("2.0"), BigDecimal("0.5")),
            maxValuationPriceAgeMillis = 86_400_000L,
            maxValuationFxAgeMillis = 86_400_000L
        )

    private fun intent(id: String, quantity: String) = BacktestTradeIntent(
        intentId = id, signalId = "signal-$id", instrumentId = "instrument",
        listingId = "listing", side = BacktestSide.BUY, quantity = BigDecimal(quantity),
        generatedAtEpochMillis = if (id == "a") 10L else 20L
    )

    private fun fx(currency: String, rate: String) = BacktestFxRate(
        baseCurrency = "USD", quoteCurrency = currency, rate = BigDecimal(rate),
        observedAtEpochMillis = 10L, availableAtEpochMillis = 10L
    )
}
