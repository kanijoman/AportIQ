package com.aportiq.app

import com.aportiq.core.domain.PortfolioSnapshot
import com.aportiq.core.domain.Position
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperTradingAccountSeedFactoryTest {
    @Test
    fun seedsPaperCashAndPositionsFromTheAccountProjection() {
        val config = PaperTradingAccountSeedFactory.create(
            accountId = "broker-a",
            displayName = "Broker A",
            currency = "USD",
            snapshot = PortfolioSnapshot(
                cashByCurrency = mapOf("USD" to BigDecimal("1250.50")),
                positions = mapOf(
                    "listing-aapl" to Position(
                        instrumentId = "instrument-aapl",
                        quantity = BigDecimal("2.5"),
                        averageCost = BigDecimal("180.25"),
                        currency = "USD",
                        listingId = "listing-aapl"
                    )
                )
            )
        )

        assertEquals("broker-a", config.accountId)
        assertEquals("USD", config.currency)
        assertEquals(0, config.initialCash.compareTo(BigDecimal("1250.50")))
        assertEquals(1, config.initialPositions.size)
        assertEquals("instrument-aapl", config.initialPositions.single().instrumentId)
        assertEquals(0, config.initialPositions.single().quantity.compareTo(BigDecimal("2.5")))
        assertEquals(0, config.initialPositions.single().averageEntryPrice.compareTo(BigDecimal("180.25")))
    }

    @Test
    fun rejectsAccountsWithCashInMoreThanOneCurrency() {
        assertThrows(IllegalArgumentException::class.java) {
            PaperTradingAccountSeedFactory.create(
                accountId = "broker-a",
                displayName = "Broker A",
                currency = "USD",
                snapshot = PortfolioSnapshot(
                    cashByCurrency = mapOf(
                        "USD" to BigDecimal("100"),
                        "EUR" to BigDecimal("50")
                    ),
                    positions = emptyMap()
                )
            )
        }
    }

    @Test
    fun rejectsPositionsInAnotherCurrency() {
        assertThrows(IllegalArgumentException::class.java) {
            PaperTradingAccountSeedFactory.create(
                accountId = "broker-a",
                displayName = "Broker A",
                currency = "USD",
                snapshot = PortfolioSnapshot(
                    cashByCurrency = mapOf("USD" to BigDecimal("100")),
                    positions = mapOf(
                        "listing-vod" to Position(
                            instrumentId = "instrument-vod",
                            quantity = BigDecimal("10"),
                            averageCost = BigDecimal("1.2"),
                            currency = "GBP",
                            listingId = "listing-vod"
                        )
                    )
                )
            )
        }
    }

    @Test
    fun rejectsLegacyPositionsWithoutAnExplicitListing() {
        assertThrows(IllegalArgumentException::class.java) {
            PaperTradingAccountSeedFactory.create(
                accountId = "broker-a",
                displayName = "Broker A",
                currency = "USD",
                snapshot = PortfolioSnapshot(
                    cashByCurrency = mapOf("USD" to BigDecimal("100")),
                    positions = mapOf(
                        "instrument-aapl" to Position("instrument-aapl", BigDecimal("1"), BigDecimal("100"), "USD", null)
                    )
                )
            )
        }
    }

    @Test
    fun rejectsMultipleListingsOfOneInstrumentBecauseBrokerIsInstrumentScoped() {
        assertThrows(IllegalArgumentException::class.java) {
            PaperTradingAccountSeedFactory.create(
                accountId = "broker-a",
                displayName = "Broker A",
                currency = "USD",
                snapshot = PortfolioSnapshot(
                    cashByCurrency = mapOf("USD" to BigDecimal("100")),
                    positions = mapOf(
                        "listing-a" to Position("instrument-aapl", BigDecimal("1"), BigDecimal("100"), "USD", "listing-a"),
                        "listing-b" to Position("instrument-aapl", BigDecimal("1"), BigDecimal("101"), "USD", "listing-b")
                    )
                )
            )
        }
    }

    @Test
    fun seedsZeroCashForAnAccountWithNoLedgerActivity() {
        val config = PaperTradingAccountSeedFactory.create(
            accountId = "broker-a",
            displayName = "Broker A",
            currency = "USD",
            snapshot = PortfolioSnapshot(emptyMap(), emptyMap())
        )
        assertEquals(0, config.initialCash.compareTo(BigDecimal.ZERO))
        assertTrue(config.initialPositions.isEmpty())
    }
}
