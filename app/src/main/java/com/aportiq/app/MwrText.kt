package com.aportiq.app

import com.aportiq.core.domain.MwrOutcome
import com.aportiq.core.domain.MwrUnavailableReason
import java.math.BigDecimal
import java.math.RoundingMode

/** Spanish text of the money-weighted return in a report (#327); the figures come from the domain. */
object MwrText {
    fun line(outcome: MwrOutcome, spanDays: Long): String = when (outcome) {
        is MwrOutcome.Available ->
            "Rentabilidad MWR (anualizada): ${percent(outcome.annualizedRate)} sobre una ventana de ${window(spanDays)}"
        is MwrOutcome.Unavailable -> when (outcome.reason) {
            MwrUnavailableReason.NOT_PROVIDED -> "MWR: no disponible (faltan flujos con fecha exacta o su FX)"
            MwrUnavailableReason.NOT_COMPUTABLE -> "MWR: no disponible (los flujos no admiten una única solución)"
        }
    }

    private fun percent(value: BigDecimal) =
        value.multiply(BigDecimal("100")).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%"

    private fun window(days: Long) = if (days < 1) "menos de 1 día" else if (days == 1L) "1 día" else "$days días"
}
