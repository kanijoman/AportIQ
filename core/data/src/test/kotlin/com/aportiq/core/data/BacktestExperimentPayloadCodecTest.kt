package com.aportiq.core.data

import com.aportiq.core.domain.BacktestCostModel
import com.aportiq.core.domain.BacktestFxRate
import com.aportiq.core.domain.BacktestRunRequest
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

    private fun request(cash: String, intents: List<BacktestTradeIntent>, fx: List<BacktestFxRate>) =
        BacktestRunRequest(
            runId = "run-1", baseCurrency = "USD", startAtEpochMillis = 1L, endAtEpochMillis = 100L,
            initialCash = BigDecimal(cash), intents = intents, fxRates = fx,
            costs = BacktestCostModel(BigDecimal("1.00"), BigDecimal("0.01"),
                BigDecimal("2.0"), BigDecimal("0.5"))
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
