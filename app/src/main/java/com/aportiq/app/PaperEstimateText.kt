package com.aportiq.app

import com.aportiq.core.domain.PaperOrderEstimate

/** Spanish text of the expected cost of a paper proposal (#300); the amounts come from the domain estimator. */
object PaperEstimateText {
    fun lines(estimate: PaperOrderEstimate): List<String> {
        val basis = when (estimate.priceBasis) {
            PaperOrderEstimate.PriceBasis.LIMIT -> "precio límite"
            PaperOrderEstimate.PriceBasis.ASK -> "ask observado"
            PaperOrderEstimate.PriceBasis.BID -> "bid observado"
        }
        val quoted = "Precio de referencia ${UiFormat.money(estimate.referencePrice, estimate.currency)} ($basis) · " +
            "importe ${UiFormat.money(estimate.notional, estimate.currency)} · " +
            "costes estimados ${UiFormat.money(estimate.costs, estimate.currency)}"
        val notionalBase = estimate.notionalBase
        val costsBase = estimate.costsBase
        val rate = estimate.fxRateToBase
        val converted = if (rate != null && notionalBase != null && costsBase != null) {
            "En ${estimate.baseCurrency} al cambio ${UiFormat.quantity(rate)}: " +
                "importe ${UiFormat.money(notionalBase, estimate.baseCurrency)} · " +
                "costes ${UiFormat.money(costsBase, estimate.baseCurrency)}"
        } else {
            "Sin tipo de cambio reciente a ${estimate.baseCurrency}: importes solo en ${estimate.currency}."
        }
        return listOf(quoted, converted)
    }
}
