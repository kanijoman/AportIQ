package com.aportiq.core.domain

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** #204: an override is keyed by the market MIC in every path; a provider code (EODHD `US`, `LSE`) is rejected. */
class MarketSessionOverrideTest {
    private fun override(code: String) = MarketSessionOverride(
        id = "o1", exchangeCode = code, sessionDate = LocalDate.parse("2026-12-04"),
        type = MarketSessionOverrideType.FULL_CLOSURE, finalCloseTimeLocal = null,
        operatorBulletinUrl = "https://operator.example/bulletin",
        announcedAtEpochMillis = 1L,
        recordedAtEpochMillis = 2L
    )

    @Test fun acceptsAMarketIdentifierCode() {
        assertEquals("XNYS", override("XNYS").exchangeCode)
    }

    @Test fun rejectsProviderExchangeCodesThatAreNotMicsRegression() {
        for (code in listOf("US", "LSE", "XNYSE", "xnys")) {
            val failure = assertThrows(code, IllegalArgumentException::class.java) { override(code) }
            assertEquals("Market session override must name the market MIC", failure.message)
        }
    }
}
