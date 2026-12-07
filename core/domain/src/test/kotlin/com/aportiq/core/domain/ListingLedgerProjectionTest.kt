package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ListingLedgerProjectionTest {
    @Test
    fun keepsPositionsAndAverageCostsSeparateForListingsOfTheSameInstrument() {
        val projection = LedgerProjector.projectDetailed(
            listOf(
                event(LedgerType.DEPOSIT, "USD", "1000", 1, "deposit-usd"),
                event(LedgerType.DEPOSIT, "JPY", "20000", 2, "deposit-jpy"),
                event(LedgerType.BUY, "USD", "-102", 3, "buy-nasdaq",
                    instrumentId = "instrument-1", listingId = "listing-nasdaq",
                    quantity = "1", unitPrice = "100", fee = "2"),
                event(LedgerType.BUY, "JPY", "-2005", 4, "buy-tokyo",
                    instrumentId = "instrument-1", listingId = "listing-tokyo",
                    quantity = "2", unitPrice = "1000", fee = "5")
            )
        )

        assertEquals(2, projection.consolidated.positions.size)
        val nasdaq = projection.consolidated.positions.getValue("listing:listing-nasdaq")
        val tokyo = projection.consolidated.positions.getValue("listing:listing-tokyo")
        assertEquals("instrument-1", nasdaq.instrumentId)
        assertEquals("listing-nasdaq", nasdaq.listingId)
        assertEquals(0, nasdaq.quantity.compareTo(d("1")))
        assertEquals(0, nasdaq.averageCost.compareTo(d("102")))
        assertEquals("USD", nasdaq.currency)
        assertEquals("listing-tokyo", tokyo.listingId)
        assertEquals(0, tokyo.quantity.compareTo(d("2")))
        assertEquals(0, tokyo.averageCost.compareTo(d("1002.5")))
        assertEquals("JPY", tokyo.currency)
    }

    @Test
    fun saleReducesOnlyTheMatchingListingPosition() {
        val projection = LedgerProjector.projectDetailed(
            listOf(
                event(LedgerType.DEPOSIT, "USD", "1000", 1, "deposit-usd"),
                event(LedgerType.DEPOSIT, "JPY", "20000", 2, "deposit-jpy"),
                event(LedgerType.BUY, "USD", "-200", 3, "buy-nasdaq",
                    instrumentId = "instrument-1", listingId = "listing-nasdaq",
                    quantity = "2", unitPrice = "100"),
                event(LedgerType.BUY, "JPY", "-2000", 4, "buy-tokyo",
                    instrumentId = "instrument-1", listingId = "listing-tokyo",
                    quantity = "2", unitPrice = "1000"),
                event(LedgerType.SELL, "USD", "50", 5, "sell-nasdaq",
                    instrumentId = "instrument-1", listingId = "listing-nasdaq",
                    quantity = "0.5", unitPrice = "100")
            )
        )

        assertEquals(0, projection.consolidated.positions.getValue("listing:listing-nasdaq").quantity.compareTo(d("1.5")))
        assertEquals(0, projection.consolidated.positions.getValue("listing:listing-tokyo").quantity.compareTo(d("2")))
    }

    @Test
    fun cannotSellAnotherListingOfTheSameEconomicInstrument() {
        assertLedgerRejected {
            LedgerProjector.project(
                listOf(
                    event(LedgerType.DEPOSIT, "USD", "100", 1, "deposit"),
                    event(LedgerType.BUY, "USD", "-10", 2, "buy-nasdaq",
                        instrumentId = "instrument-1", listingId = "listing-nasdaq",
                        quantity = "1", unitPrice = "10"),
                    event(LedgerType.SELL, "USD", "10", 3, "sell-tokyo",
                        instrumentId = "instrument-1", listingId = "listing-tokyo",
                        quantity = "1", unitPrice = "10")
                )
            )
        }
    }

    @Test
    fun preservesLegacyPositionKeyAndNullListingForHistoricalTrades() {
        val snapshot = LedgerProjector.project(
            listOf(
                event(LedgerType.DEPOSIT, "EUR", "100", 1, "deposit"),
                event(LedgerType.BUY, "EUR", "-20", 2, "legacy-buy",
                    instrumentId = "legacy-instrument", quantity = "2", unitPrice = "10")
            )
        )

        val legacy = snapshot.positions.getValue("legacy-instrument")
        assertNull(legacy.listingId)
        assertEquals("legacy-instrument", legacy.instrumentId)
        assertEquals(0, legacy.quantity.compareTo(d("2")))
    }

    @Test
    fun reversalMustPreserveListingIdentity() {
        assertLedgerRejected {
            LedgerProjector.project(
                listOf(
                    event(LedgerType.DEPOSIT, "USD", "100", 1, "deposit"),
                    event(LedgerType.BUY, "USD", "-10", 2, "buy",
                        instrumentId = "instrument-1", listingId = "listing-nasdaq",
                        quantity = "1", unitPrice = "10"),
                    event(LedgerType.BUY, "USD", "-10", 3, "reversal",
                        instrumentId = "instrument-1", listingId = "listing-tokyo",
                        quantity = "1", unitPrice = "10").copy(reversesEventId = "buy")
                )
            )
        }
    }

    @Test
    fun cashAndTransferEventsCannotCarryListingIdentity() {
        assertLedgerRejected {
            LedgerProjector.project(
                listOf(
                    event(LedgerType.DEPOSIT, "USD", "10", 1, "deposit",
                        listingId = "listing-nasdaq")
                )
            )
        }
    }


    @Test
    fun consolidatesTheSameListingAcrossBrokerAccountsWithoutMixingAccountPositions() {
        val projection = LedgerProjector.projectDetailed(
            listOf(
                event(LedgerType.DEPOSIT, "USD", "100", 1, "deposit-a", account = "broker-a"),
                event(LedgerType.DEPOSIT, "USD", "200", 2, "deposit-b", account = "broker-b"),
                event(LedgerType.BUY, "USD", "-11", 3, "buy-a",
                    instrumentId = "instrument-1", listingId = "listing-us",
                    quantity = "1", unitPrice = "10", fee = "1", account = "broker-a"),
                event(LedgerType.BUY, "USD", "-42", 4, "buy-b",
                    instrumentId = "instrument-1", listingId = "listing-us",
                    quantity = "2", unitPrice = "20", fee = "2", account = "broker-b")
            )
        )

        val consolidated = projection.consolidated.positions.getValue("listing:listing-us")
        val accountA = projection.accounts.getValue("broker-a")
        val accountB = projection.accounts.getValue("broker-b")

        assertEquals(0, projection.consolidated.cashByCurrency.getValue("USD").compareTo(d("247")))
        assertEquals(0, accountA.cashByCurrency.getValue("USD").compareTo(d("89")))
        assertEquals(0, accountB.cashByCurrency.getValue("USD").compareTo(d("158")))
        assertEquals(0, consolidated.quantity.compareTo(d("3")))
        assertEquals(0, consolidated.averageCost.compareTo(d("17.6666666666666667")))
        assertEquals(0, accountA.positions.getValue("listing:listing-us").quantity.compareTo(d("1")))
        assertEquals(0, accountA.positions.getValue("listing:listing-us").averageCost.compareTo(d("11")))
        assertEquals(0, accountB.positions.getValue("listing:listing-us").quantity.compareTo(d("2")))
        assertEquals(0, accountB.positions.getValue("listing:listing-us").averageCost.compareTo(d("21")))
    }


    @Test
    fun saleFromOneAccountReducesOnlyThatAccountsListingPosition() {
        val projection = LedgerProjector.projectDetailed(
            listOf(
                event(LedgerType.DEPOSIT, "USD", "100", 1, "deposit-a", account = "broker-a"),
                event(LedgerType.DEPOSIT, "USD", "200", 2, "deposit-b", account = "broker-b"),
                event(LedgerType.BUY, "USD", "-11", 3, "buy-a",
                    instrumentId = "instrument-1", listingId = "listing-us",
                    quantity = "1", unitPrice = "10", fee = "1", account = "broker-a"),
                event(LedgerType.BUY, "USD", "-42", 4, "buy-b",
                    instrumentId = "instrument-1", listingId = "listing-us",
                    quantity = "2", unitPrice = "20", fee = "2", account = "broker-b"),
                event(LedgerType.SELL, "USD", "9.5", 5, "sell-a",
                    instrumentId = "instrument-1", listingId = "listing-us",
                    quantity = "0.5", unitPrice = "20", fee = "0.5", account = "broker-a")
            )
        )

        val consolidated = projection.consolidated.positions.getValue("listing:listing-us")
        val accountA = projection.accounts.getValue("broker-a").positions.getValue("listing:listing-us")
        val accountB = projection.accounts.getValue("broker-b").positions.getValue("listing:listing-us")

        assertEquals(0, consolidated.quantity.compareTo(d("2.5")))
        assertEquals(0, consolidated.averageCost.compareTo(d("19")))
        assertEquals(0, accountA.quantity.compareTo(d("0.5")))
        assertEquals(0, accountA.averageCost.compareTo(d("11")))
        assertEquals(0, accountB.quantity.compareTo(d("2")))
        assertEquals(0, accountB.averageCost.compareTo(d("21")))
    }

    @Test
    fun rejectsOneListingRecordedInDifferentTradingCurrenciesAcrossAccounts() {
        assertLedgerRejected {
            LedgerProjector.projectDetailed(
                listOf(
                    event(LedgerType.DEPOSIT, "USD", "100", 1, "deposit-usd", account = "broker-us"),
                    event(LedgerType.DEPOSIT, "EUR", "100", 2, "deposit-eur", account = "broker-eu"),
                    event(LedgerType.BUY, "USD", "-10", 3, "buy-us",
                        instrumentId = "instrument-1", listingId = "listing-us",
                        quantity = "1", unitPrice = "10", account = "broker-us"),
                    event(LedgerType.BUY, "EUR", "-10", 4, "buy-eu",
                        instrumentId = "instrument-1", listingId = "listing-us",
                        quantity = "1", unitPrice = "10", account = "broker-eu")
                )
            )
        }
    }

    private fun event(
        type: LedgerType,
        currency: String,
        cash: String,
        timestamp: Long,
        id: String,
        instrumentId: String? = null,
        listingId: String? = null,
        quantity: String = "0",
        unitPrice: String = "0",
        fee: String = "0",
        account: String = "broker"
    ) = LedgerEvent(
        type = type,
        currency = currency,
        cashAmount = d(cash),
        instrumentId = instrumentId,
        listingId = listingId,
        quantity = d(quantity),
        unitPrice = d(unitPrice),
        fee = d(fee),
        occurredAtEpochMillis = timestamp,
        id = id,
        brokerAccountId = account,
        accountAttribution = AccountAttribution.ACCOUNT
    )

    private fun d(value: String) = BigDecimal(value)

    private fun assertLedgerRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected LedgerException")
        } catch (_: LedgerException) {
            // Expected: ledger cannot mix different listing identities.
        }
    }
}
