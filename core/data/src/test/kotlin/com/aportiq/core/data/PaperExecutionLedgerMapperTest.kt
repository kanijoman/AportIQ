package com.aportiq.core.data

import com.aportiq.core.domain.BrokerExecution
import com.aportiq.core.domain.BrokerOrderSide
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class PaperExecutionLedgerMapperTest {
    private fun execution(
        side: BrokerOrderSide,
        quantity: String = "2",
        price: String = "10",
        fee: String = "1"
    ) = BrokerExecution(
        executionId = "fill-123",
        brokerOrderId = "order-1",
        accountId = "paper-account",
        instrumentId = "instrument-1",
        side = side,
        quantity = BigDecimal(quantity),
        price = BigDecimal(price),
        fee = BigDecimal(fee),
        currency = "EUR",
        executedAtEpochMillis = 1234L
    )

    @Test fun buyFillMapsGrossPlusFeeToNegativeCashAndPreservesAttribution() {
        val event = PaperExecutionLedgerMapper.toLedgerEvent(
            execution(BrokerOrderSide.BUY), "portfolio-1", "listing-1"
        )
        assertEquals("paper-fill-fill-123", event.id)
        assertEquals("BUY", event.type)
        assertEquals("instrument-1", event.instrumentId)
        assertEquals("listing-1", event.listingId)
        assertEquals("paper-account", event.brokerAccountId)
        assertEquals("ACCOUNT", event.accountAttribution)
        assertEquals("2", event.quantity)
        assertEquals("10", event.unitPrice)
        assertEquals("1", event.fee)
        assertEquals("-21", BigDecimal(event.cashAmount).stripTrailingZeros().toPlainString())
        assertEquals(1234L, event.occurredAtEpochMillis)
    }

    @Test fun sellFillMapsNetProceedsToPositiveCash() {
        val event = PaperExecutionLedgerMapper.toLedgerEvent(
            execution(BrokerOrderSide.SELL, quantity = "3", price = "12", fee = "2"),
            "portfolio-1", "listing-1"
        )
        assertEquals("SELL", event.type)
        assertEquals("34", BigDecimal(event.cashAmount).stripTrailingZeros().toPlainString())
    }

    @Test fun rejectsInvalidEconomicValuesAndMissingAttribution() {
        val invalid = listOf(
            execution(BrokerOrderSide.BUY, quantity = "0"),
            execution(BrokerOrderSide.BUY, price = "-1"),
            execution(BrokerOrderSide.SELL, fee = "-0.01")
        )
        invalid.forEach { value ->
            try {
                PaperExecutionLedgerMapper.toLedgerEvent(value, "portfolio-1", "listing-1")
                throw AssertionError("Invalid execution must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
        try {
            PaperExecutionLedgerMapper.toLedgerEvent(execution(BrokerOrderSide.BUY), "", "listing-1")
            throw AssertionError("Missing portfolio must be rejected")
        } catch (_: IllegalArgumentException) { }
    }
}
