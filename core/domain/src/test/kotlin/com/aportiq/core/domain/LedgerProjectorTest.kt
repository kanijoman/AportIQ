package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Test

class LedgerProjectorTest {
    private fun d(value: String) = BigDecimal(value)

    @Test fun buysAndPartialSalesPreserveWeightedAverageCost() {
        val events = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("1000"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.BUY, "EUR", d("-202"), "ABC", d("2"), d("100"), d("2"), 2),
            LedgerEvent(LedgerType.BUY, "EUR", d("-153"), "ABC", d("1"), d("150"), d("3"), 3),
            LedgerEvent(LedgerType.SELL, "EUR", d("48"), "ABC", d("0.5"), d("100"), d("2"), 4)
        )
        val result = LedgerProjector.project(events)
        assertEquals(0, result.cashByCurrency["EUR"]!!.compareTo(d("693")))
        assertEquals(0, result.positions["ABC"]!!.quantity.compareTo(d("2.5")))
        assertEquals(0, result.positions["ABC"]!!.averageCost.compareTo(d("118.3333333333333333")))
    }

    @Test fun sameTimestampEventsRetainStableInputOrder() {
        val events = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("10"), occurredAtEpochMillis = 100),
            LedgerEvent(LedgerType.BUY, "EUR", d("-10"), "ABC", d("1"), d("10"), d("0"), 100)
        )
        val result = LedgerProjector.project(events)
        assertEquals(0, result.cashByCurrency["EUR"]!!.compareTo(d("0")))
        assertEquals(0, result.positions["ABC"]!!.quantity.compareTo(d("1")))
    }

    @Test fun compensatingEventVoidsOriginalAndRebuildsLedger() {
        val deposit = LedgerEvent(LedgerType.DEPOSIT, "EUR", d("100"), occurredAtEpochMillis = 1, id = "deposit")
        val buy = LedgerEvent(LedgerType.BUY, "EUR", d("-20"), "ABC", d("2"), d("10"), d("0"), 2, id = "buy")
        val reversal = buy.copy(occurredAtEpochMillis = 3, id = "buy-reversal", reversesEventId = "buy")
        val result = LedgerProjector.project(listOf(deposit, buy, reversal))
        assertEquals(0, result.cashByCurrency["EUR"]!!.compareTo(d("100")))
        assertTrue(result.positions.isEmpty())
    }

    @Test fun rejectsUnknownReversalTarget() {
        val reversal = LedgerEvent(LedgerType.DEPOSIT, "EUR", d("10"), occurredAtEpochMillis = 2, id = "reversal", reversesEventId = "missing")
        try { LedgerProjector.project(listOf(reversal)); fail("Expected unknown reversal target rejection") }
        catch (_: LedgerException) { }
    }

    @Test fun rejectsDuplicateReversalsOfSameEvent() {
        val original = LedgerEvent(LedgerType.DEPOSIT, "EUR", d("100"), occurredAtEpochMillis = 1, id = "deposit")
        val first = original.copy(occurredAtEpochMillis = 2, id = "reversal-1", reversesEventId = "deposit")
        val second = original.copy(occurredAtEpochMillis = 3, id = "reversal-2", reversesEventId = "deposit")
        try { LedgerProjector.project(listOf(original, first, second)); fail("Expected duplicate reversal rejection") }
        catch (_: LedgerException) { }
    }

    @Test fun rejectsReversalThatChangesOriginalEconomics() {
        val original = LedgerEvent(LedgerType.DEPOSIT, "EUR", d("100"), occurredAtEpochMillis = 1, id = "deposit")
        val altered = original.copy(cashAmount = d("99"), occurredAtEpochMillis = 2, id = "reversal", reversesEventId = "deposit")
        try { LedgerProjector.project(listOf(original, altered)); fail("Expected altered compensating event rejection") }
        catch (_: LedgerException) { }
    }

    @Test fun rejectsOverselling() {
        val events = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("100"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.BUY, "EUR", d("-50"), "ABC", d("1"), d("50"), d("0"), 2),
            LedgerEvent(LedgerType.SELL, "EUR", d("10"), "ABC", d("2"), d("5"), d("0"), 3)
        )
        try { LedgerProjector.project(events); fail("Expected oversell rejection") }
        catch (_: LedgerException) { }
    }

    @Test fun rejectsWithdrawalThatWouldOverdrawCash() {
        val events = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("20"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.WITHDRAWAL, "EUR", d("-25"), occurredAtEpochMillis = 2)
        )
        try { LedgerProjector.project(events); fail("Expected cash overdraft rejection") }
        catch (_: LedgerException) { }
    }

    @Test fun rejectsBuyWhenCashIsInsufficient() {
        val events = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("50"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.BUY, "EUR", d("-51"), "ABC", d("1"), d("50"), d("1"), 2)
        )
        try { LedgerProjector.project(events); fail("Expected insufficient cash rejection") }
        catch (_: LedgerException) { }
    }

    @Test fun rejectsNegativeFees() {
        val event = LedgerEvent(LedgerType.DEPOSIT, "EUR", d("20"), fee = d("-1"), occurredAtEpochMillis = 1)
        try { LedgerProjector.project(listOf(event)); fail("Expected negative fee rejection") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun exactDecimalValuesAreNotConvertedThroughBinaryFloatingPoint() {
        val result = LedgerProjector.project(listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("0.30"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.BUY, "EUR", d("-0.30"), "ABC", d("3"), d("0.10"), d("0"), 2)
        ))
        assertEquals(0, result.cashByCurrency["EUR"]!!.compareTo(d("0")))
        assertEquals(0, result.positions["ABC"]!!.averageCost.compareTo(d("0.10")))
    }

    @Test fun rejectsCashFlowsWithInstrumentOrTradingFields() {
        val invalidEvents = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("100"), instrumentId = "ABC", occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.WITHDRAWAL, "EUR", d("-10"), quantity = d("1"), occurredAtEpochMillis = 2),
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("100"), fee = d("1"), occurredAtEpochMillis = 3),
            LedgerEvent(LedgerType.WITHDRAWAL, "EUR", d("-10"), unitPrice = d("2"), occurredAtEpochMillis = 4)
        )
        invalidEvents.forEach { event ->
            try { LedgerProjector.project(listOf(event)); fail("Expected invalid cash-flow fields to be rejected") }
            catch (_: LedgerException) { }
        }
    }

    @Test fun fullLiquidationRemovesPositionAndItsRemainingCost() {
        val result = LedgerProjector.project(listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("1000"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.BUY, "EUR", d("-30.02"), "ABC", d("3"), d("10"), d("0.02"), 2),
            LedgerEvent(LedgerType.SELL, "EUR", d("10"), "ABC", d("1"), d("10"), d("0"), 3),
            LedgerEvent(LedgerType.SELL, "EUR", d("20"), "ABC", d("2"), d("10"), d("0"), 4)
        ))
        assertTrue(result.positions.isEmpty())
        assertEquals(0, result.cashByCurrency.getValue("EUR").compareTo(d("999.98")))
    }

    @Test fun repeatedPartialSalesKeepRemainingCostConsistentToDocumentedScale() {
        val result = LedgerProjector.project(listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("1000"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.BUY, "EUR", d("-100.01"), "ABC", d("3"), d("33.33"), d("0.02"), 2),
            LedgerEvent(LedgerType.SELL, "EUR", d("10"), "ABC", d("1"), d("10"), d("0"), 3),
            LedgerEvent(LedgerType.SELL, "EUR", d("10"), "ABC", d("1"), d("10"), d("0"), 4)
        ))
        val position = result.positions.getValue("ABC")
        assertEquals(0, position.quantity.compareTo(d("1")))
        assertEquals(0, position.averageCost.compareTo(d("33.3366666666666667")))
    }

    @Test fun rejectsCashFlowsWithNonZeroFeesEvenWhenFeeWouldBePositive() {
        val event = LedgerEvent(LedgerType.DEPOSIT, "EUR", d("100"), fee = d("0.50"), occurredAtEpochMillis = 1)
        try { LedgerProjector.project(listOf(event)); fail("Expected fee on cash flow rejection") }
        catch (_: LedgerException) { }
    }

    @Test fun rejectsDuplicateNonBlankLedgerEventIds() {
        val first = LedgerEvent(
            LedgerType.DEPOSIT, "EUR", d("100"), occurredAtEpochMillis = 1, id = "duplicate-id"
        )
        val second = LedgerEvent(
            LedgerType.DEPOSIT, "EUR", d("50"), occurredAtEpochMillis = 2, id = "duplicate-id"
        )
        try {
            LedgerProjector.project(listOf(first, second))
            fail("Expected duplicate ledger event IDs to be rejected")
        } catch (_: LedgerException) {
            // Expected: event identity must be unique within a portfolio ledger.
        }
    }

    @Test fun rejectsCompensatingEventThatPredatesItsOriginal() {
        val original = LedgerEvent(
            LedgerType.DEPOSIT, "EUR", d("100"), occurredAtEpochMillis = 100, id = "deposit"
        )
        val reversal = original.copy(
            occurredAtEpochMillis = 99, id = "deposit-reversal", reversesEventId = "deposit"
        )
        try {
            LedgerProjector.project(listOf(original, reversal))
            fail("Expected a reversal predating its original to be rejected")
        } catch (_: LedgerException) {
            // Expected: the ledger cannot compensate an event before it occurred.
        }
    }

    @Test fun reversingPartialSaleRestoresQuantityAverageCostAndCashExactly() {
        val deposit = LedgerEvent(
            LedgerType.DEPOSIT, "EUR", d("500"), occurredAtEpochMillis = 1, id = "deposit",
            brokerAccountId = "broker-a", accountAttribution = AccountAttribution.ACCOUNT
        )
        val buy = LedgerEvent(
            LedgerType.BUY, "EUR", d("-303"), "ABC", d("3"), d("100"), d("3"),
            2, id = "buy", brokerAccountId = "broker-a",
            accountAttribution = AccountAttribution.ACCOUNT
        )
        val sale = LedgerEvent(
            LedgerType.SELL, "EUR", d("118"), "ABC", d("1"), d("120"), d("2"),
            3, id = "sale", brokerAccountId = "broker-a",
            accountAttribution = AccountAttribution.ACCOUNT
        )
        val reversal = sale.copy(
            occurredAtEpochMillis = 4,
            id = "sale-reversal",
            reversesEventId = "sale"
        )

        val projection = LedgerProjector.projectDetailed(listOf(deposit, buy, sale, reversal))
        val consolidated = projection.consolidated
        val account = projection.accounts.getValue("broker-a")

        assertEquals(0, consolidated.cashByCurrency.getValue("EUR").compareTo(d("197")))
        assertEquals(0, consolidated.positions.getValue("ABC").quantity.compareTo(d("3")))
        assertEquals(0, consolidated.positions.getValue("ABC").averageCost.compareTo(d("101")))
        assertEquals(0, account.cashByCurrency.getValue("EUR").compareTo(d("197")))
        assertEquals(0, account.positions.getValue("ABC").quantity.compareTo(d("3")))
        assertEquals(0, account.positions.getValue("ABC").averageCost.compareTo(d("101")))
    }

}
