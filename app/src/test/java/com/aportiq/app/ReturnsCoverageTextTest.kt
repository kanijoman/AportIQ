package com.aportiq.app

import com.aportiq.core.domain.ReturnsCoverage
import org.junit.Assert.assertEquals
import org.junit.Test

/** #300: the TWR line says what it is calculated from. */
class ReturnsCoverageTextTest {
    private val day = 86_400_000L

    @Test fun saysValuationsSpanAndWidestGap() {
        assertEquals(
            "Base del TWR: 4 valoraciones en 6 días · hueco máximo 4 días",
            ReturnsCoverageText.line(ReturnsCoverage(4, 6 * day, 4 * day))
        )
    }

    @Test fun singularDayAndSubDayGapsAreReadable() {
        assertEquals(
            "Base del TWR: 2 valoraciones en 1 día · hueco máximo 1 día",
            ReturnsCoverageText.line(ReturnsCoverage(2, day, day))
        )
        assertEquals(
            "Base del TWR: 2 valoraciones en menos de 1 día · hueco máximo menos de 1 día",
            ReturnsCoverageText.line(ReturnsCoverage(2, day / 2, day / 2))
        )
    }
}
