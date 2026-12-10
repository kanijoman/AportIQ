package com.aportiq.app

import com.aportiq.core.domain.CurrencyPortfolioValuation
import com.aportiq.core.domain.PortfolioMarketValuation
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** #205: summaries showed a literal `\n`, and a cancelled coroutine was turned into a user-facing error. */
class PortfolioSummaryTextTest {
    @Test fun marketValuationSummaryUsesRealLineBreaksRegression() {
        val valuation = PortfolioMarketValuation(
            byCurrency = mapOf(
                "EUR" to CurrencyPortfolioValuation("EUR", BigDecimal("10"), BigDecimal("5")),
                "USD" to CurrencyPortfolioValuation("USD", BigDecimal("1"), BigDecimal("2"))
            ),
            missingPriceListingIds = setOf("listing-a", "listing-b")
        )

        val text = PortfolioSummaryText.marketValuation(valuation)

        assertFalse(text.contains("\\n"))
        assertEquals(
            listOf(
                "Valoración por divisa (RAW EODHD, máximo 7 días; sin conversión FX):",
                "EUR: efectivo 10,00\u00A0€ + posiciones 5,00\u00A0€ = 15,00\u00A0€",
                "USD: efectivo 1,00\u00A0$ + posiciones 2,00\u00A0$ = 3,00\u00A0$",
                "Sin precio reciente o listing: listing-a, listing-b"
            ),
            text.lines()
        )
    }

    @Test fun emptyMarketValuationSaysSoOnItsOwnLine() {
        val text = PortfolioSummaryText.marketValuation(PortfolioMarketValuation(emptyMap(), emptySet()))
        assertEquals("Sin efectivo ni precios de mercado disponibles.", text.lines().last())
    }

    @Test fun periodicCollectionSeparatesReportsWithBlankLinesRegression() {
        val text = PortfolioSummaryText.periodicCollection(listOf("A1\nA2", "B1"))

        assertFalse(text.contains("\\n"))
        assertEquals(listOf("Informe global · 2 carteras · periodo común UTC", "", "A1", "A2", "", "B1"), text.lines())
    }

    @Test fun cancellationIsRethrownWhileOtherFailuresAreCapturedRegression() {
        assertThrows(CancellationException::class.java) {
            runBlocking { runCatchingCancellable { throw CancellationException("cancelled") } }
        }
        val failure = runCatchingCancellable { throw IllegalStateException("boom") }
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
        assertEquals(3, runCatchingCancellable { 3 }.getOrNull())
    }
}
