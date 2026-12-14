package com.aportiq.app

import com.aportiq.core.domain.PaperOrderEstimate
import com.aportiq.core.domain.PaperOrderExposureImpact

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

    /** Exposure before → after the proposal, informational: the risk gate decides against the profile limits. */
    fun exposureLines(impact: PaperOrderExposureImpact): List<String> = listOf(
        "Exposición al instrumento: ${step(impact.instrumentBefore, impact.instrumentAfter, impact.baseCurrency)} " +
            "(${UiFormat.percent(impact.instrumentFractionBefore, 1)} → " +
            "${UiFormat.percent(impact.instrumentFractionAfter, 1)} del patrimonio)",
        "Exposición invertida: ${step(impact.portfolioBefore, impact.portfolioAfter, impact.baseCurrency)} " +
            "(${UiFormat.percent(impact.portfolioFractionBefore, 1)} → " +
            "${UiFormat.percent(impact.portfolioFractionAfter, 1)} del patrimonio)"
    )

    private fun step(before: java.math.BigDecimal, after: java.math.BigDecimal, currency: String) =
        "${UiFormat.money(before, currency)} → ${UiFormat.money(after, currency)}"
}
