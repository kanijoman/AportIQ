package com.aportiq.app

import com.aportiq.core.domain.PaperOrderEstimate
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

/** #300: the proposal says what it is expected to cost, with its price basis, and says so when FX is missing. */
class PaperEstimateTextTest {
    private fun estimate(fx: String?) = PaperOrderEstimate(
        priceBasis = PaperOrderEstimate.PriceBasis.ASK, referencePrice = BigDecimal("100.05"), currency = "USD",
        notional = BigDecimal("1000.50"), costs = BigDecimal("3.01"), baseCurrency = "EUR",
        fxRateToBase = fx?.let(::BigDecimal), notionalBase = fx?.let { BigDecimal("800.40") },
        costsBase = fx?.let { BigDecimal("2.41") }
    )

    private fun usd(v: String) = UiFormat.money(BigDecimal(v), "USD")
    private fun eur(v: String) = UiFormat.money(BigDecimal(v), "EUR")

    @Test fun showsPriceBasisAmountsAndTheBaseCurrencyConversion() {
        assertEquals(
            listOf(
                "Precio de referencia ${usd("100.05")} (ask observado) · importe ${usd("1000.50")} · " +
                    "costes estimados ${usd("3.01")}",
                "En EUR al cambio 0,8: importe ${eur("800.40")} · costes ${eur("2.41")}"
            ),
            PaperEstimateText.lines(estimate("0.8"))
        )
    }

    @Test fun withoutFxItSaysAmountsAreOnlyInTheQuoteCurrency() {
        assertEquals(
            "Sin tipo de cambio reciente a EUR: importes solo en USD.",
            PaperEstimateText.lines(estimate(null)).last()
        )
    }

    @Test fun limitAndBidBasesHaveTheirOwnWording() {
        fun basis(b: PaperOrderEstimate.PriceBasis) =
            PaperEstimateText.lines(estimate("1").let { it.copy(priceBasis = b) }).first()
        assertEquals(true, basis(PaperOrderEstimate.PriceBasis.LIMIT).contains("(precio límite)"))
        assertEquals(true, basis(PaperOrderEstimate.PriceBasis.BID).contains("(bid observado)"))
    }
}
