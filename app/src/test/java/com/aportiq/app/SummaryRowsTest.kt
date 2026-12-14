package com.aportiq.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryRowsTest {
    @Test
    fun linesSplitIntoLabelAndValueAtTheDashOrTheColon() {
        val rows = SummaryRows.parse("Efectivo consolidado — EUR: 10\nEUR: efectivo 1 + posiciones 2 = 3")

        assertEquals(SummaryRow("Efectivo consolidado", "EUR: 10"), rows[0])
        assertEquals(SummaryRow("EUR", "efectivo 1 + posiciones 2 = 3"), rows[1])
    }

    @Test
    fun aLineWithoutSeparatorIsPlainTextAndBlankLinesAreDropped() {
        val rows = SummaryRows.parse(listOf("Sin posiciones", "", "   ", "Otra línea").joinToString("\n"))

        assertEquals(listOf(SummaryRow(null, "Sin posiciones"), SummaryRow(null, "Otra línea")), rows)
    }

    @Test
    fun aHeaderEndingInAColonKeepsItsWholeTextAsTheValue() {
        val rows = SummaryRows.parse("Valoración por divisa (máximo 7 días):")

        assertEquals(listOf(SummaryRow(null, "Valoración por divisa (máximo 7 días):")), rows)
    }

    @Test
    fun missingOrUnavailableDataIsFlaggedAsAWarning() {
        val rows = SummaryRows.parse(
            "Sin precio reciente o listing: a, b\nInforme no disponible: datos incompletos\nSin posiciones"
        )

        assertTrue(rows[0].warning)
        assertTrue(rows[1].warning)
        assertFalse(rows[2].warning)
        assertEquals("Sin precio reciente o listing: a, b", rows[0].value)
    }

    @Test
    fun emptyTextHasNoRows() {
        assertEquals(emptyList<SummaryRow>(), SummaryRows.parse(""))
    }

    @Test
    fun aLabelledRowIsSpokenAsOneSentenceAndAPlainRowAsItsText() {
        assertEquals("Efectivo: 10 EUR", SummaryRow("Efectivo", "10 EUR").spoken())
        assertEquals("Sin posiciones", SummaryRow(null, "Sin posiciones").spoken())
    }
}
