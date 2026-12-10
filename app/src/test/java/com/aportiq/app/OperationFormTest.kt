package com.aportiq.app

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Test

class OperationFormTest {
    private val scope = SaverScope { true }

    private fun filled() = OperationForm(cashFlowCurrency = "USD").apply {
        eventType = "BUY"
        quantity = "2"
        price = "10.5"
        fee = "1"
        cashFlow = "100"
        cashFlowAttribution = "PORTFOLIO"
        transferAmount = "7"
    }

    @Test
    fun survivesRotationAndProcessDeathThroughItsSaver() {
        val saved = with(OperationForm.Saver) { scope.save(filled()) }
        val restored = requireNotNull(OperationForm.Saver.restore(requireNotNull(saved)))

        assertEquals("BUY", restored.eventType)
        assertEquals("2", restored.quantity)
        assertEquals("10.5", restored.price)
        assertEquals("1", restored.fee)
        assertEquals("100", restored.cashFlow)
        assertEquals("USD", restored.cashFlowCurrency)
        assertEquals("PORTFOLIO", restored.cashFlowAttribution)
        assertEquals("7", restored.transferAmount)
    }

    @Test
    fun clearingAfterARecordedOperationKeepsTheKindCurrencyAndAttribution() {
        val form = filled()
        form.clearAmounts()

        assertEquals("", form.quantity)
        assertEquals("", form.price)
        assertEquals("0", form.fee)
        assertEquals("", form.cashFlow)
        assertEquals("", form.transferAmount)
        assertEquals("BUY", form.eventType)
        assertEquals("USD", form.cashFlowCurrency)
        assertEquals("PORTFOLIO", form.cashFlowAttribution)
    }

    @Test
    fun theOnlyOperationsThatNeedAListingAreTradesAndOnlyTransfersNeedTwoAccounts() {
        assertEquals(true, OperationForm().apply { eventType = "SELL" }.needsListing)
        assertEquals(false, OperationForm().apply { eventType = "DEPOSIT" }.needsListing)
        assertEquals(true, OperationForm().apply { eventType = "TRANSFER" }.isTransfer)
        assertEquals(false, OperationForm().apply { eventType = "BUY" }.isTransfer)
    }
}
