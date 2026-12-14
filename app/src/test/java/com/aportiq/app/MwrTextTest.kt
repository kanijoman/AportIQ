package com.aportiq.app

import com.aportiq.core.domain.MwrOutcome
import com.aportiq.core.domain.MwrUnavailableReason
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

/** #327: the report line states the MWR is annualized and over what window, or why it is missing. */
class MwrTextTest {
    @Test fun anAvailableRateIsAnnualizedAndNamesItsWindow() {
        assertEquals(
            "Rentabilidad MWR (anualizada): 12.35% sobre una ventana de 30 días",
            MwrText.line(MwrOutcome.Available(BigDecimal("0.123456")), spanDays = 30)
        )
    }

    @Test fun aWindowUnderADayIsStatedAsSuch() {
        assertEquals(
            "Rentabilidad MWR (anualizada): -1.00% sobre una ventana de menos de 1 día",
            MwrText.line(MwrOutcome.Available(BigDecimal("-0.01")), spanDays = 0)
        )
    }

    @Test fun missingFlowsAndUncomputableSeriesGiveDifferentReasons() {
        assertEquals(
            "MWR: no disponible (faltan flujos con fecha exacta o su FX)",
            MwrText.line(MwrOutcome.Unavailable(MwrUnavailableReason.NOT_PROVIDED), spanDays = 30)
        )
        assertEquals(
            "MWR: no disponible (los flujos no admiten una única solución)",
            MwrText.line(MwrOutcome.Unavailable(MwrUnavailableReason.NOT_COMPUTABLE), spanDays = 30)
        )
    }
}
