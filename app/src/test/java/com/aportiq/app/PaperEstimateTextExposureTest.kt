package com.aportiq.app

import com.aportiq.core.domain.PaperOrderExposureImpact
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #300: the exposure impact of a proposal reads as before → after, in base currency and as a share of equity. */
class PaperEstimateTextExposureTest {
    private val impact = PaperOrderExposureImpact(
        "EUR", BigDecimal("20000"), BigDecimal("4000"), BigDecimal("4900"), BigDecimal("7000"), BigDecimal("7900")
    )

    @Test fun showsInstrumentAndInvestedExposureBeforeAndAfterWithTheShareOfEquity() {
        val lines = PaperEstimateText.exposureLines(impact)
        assertEquals(2, lines.size)
        assertTrue(lines[0], lines[0].startsWith("Exposición al instrumento"))
        assertTrue(lines[0], lines[0].contains("20,0\u00A0%") && lines[0].contains("24,5\u00A0%"))
        assertTrue(lines[1], lines[1].startsWith("Exposición invertida"))
        assertTrue(lines[1], lines[1].contains("35,0\u00A0%") && lines[1].contains("39,5\u00A0%"))
    }
}
