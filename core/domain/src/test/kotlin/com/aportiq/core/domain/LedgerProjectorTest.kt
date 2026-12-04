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
        // Weighted acquisition cost: (202 + 153) / 3 = 118.333...; sale does not change unit cost.
        assertEquals(0, result.positions["ABC"]!!.averageCost.compareTo(d("118.3333333333333333")))
    }

    @Test fun rejectsOverselling() {
        val events = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("100"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.BUY, "EUR", d("-50"), "ABC", d("1"), d("50"), d("0"), 2),
            LedgerEvent(LedgerType.SELL, "EUR", d("10"), "ABC", d("2"), d("5"), d("0"), 3)
        )
        try {
            LedgerProjector.project(events)
            fail("Expected oversell rejection")
        } catch (_: LedgerException) { }
    }
    @Test fun rejectsWithdrawalThatWouldOverdrawCash() {
        val events = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("20"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.WITHDRAWAL, "EUR", d("-25"), occurredAtEpochMillis = 2)
        )
        try {
            LedgerProjector.project(events)
            fail("Expected cash overdraft rejection")
        } catch (_: LedgerException) { }
    }

    @Test fun rejectsBuyWhenCashIsInsufficient() {
        val events = listOf(
            LedgerEvent(LedgerType.DEPOSIT, "EUR", d("50"), occurredAtEpochMillis = 1),
            LedgerEvent(LedgerType.BUY, "EUR", d("-51"), "ABC", d("1"), d("50"), d("1"), 2)
        )
        try {
            LedgerProjector.project(events)
            fail("Expected insufficient cash rejection")
        } catch (_: LedgerException) { }
    }
}
