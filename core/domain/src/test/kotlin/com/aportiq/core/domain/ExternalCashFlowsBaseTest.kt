package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** #327: owner flows reach the MWR in base currency, dated exactly and converted with their own event FX. */
class ExternalCashFlowsBaseTest {
    private val day = 86_400_000L
    private fun d(v: String) = BigDecimal(v)
    private fun event(
        type: LedgerType, amount: String, at: Long, currency: String = "EUR",
        id: String = "", reverses: String? = null
    ) =
        LedgerEvent(type, currency, d(amount), occurredAtEpochMillis = at, id = id, reversesEventId = reverses)

    private fun flows(events: List<LedgerEvent>, fx: List<FxObservation> = emptyList(), valuationAt: Long = 100 * day) =
        ExternalCashFlowsBase.of(events, "EUR", valuationAt, 400 * day, fx)

    @Test fun depositsAndWithdrawalsKeepTheirExactInstantAndAreUnsignedWithAType() {
        val result = flows(listOf(
            event(LedgerType.DEPOSIT, "1000", 3 * day + 17),
            event(LedgerType.WITHDRAWAL, "-200", 9 * day + 5)
        ))
        assertEquals(listOf(3 * day + 17, 9 * day + 5), result.map { it.occurredAtEpochMillis })
        assertEquals(listOf(ExternalCashFlowType.DEPOSIT, ExternalCashFlowType.WITHDRAWAL), result.map { it.type })
        assertEquals(0, result[1].amount.compareTo(d("200")))
    }

    @Test fun aForeignDepositUsesTheRateOfItsOwnDayNotTheLatestOne() {
        val fx = listOf(
            FxObservation("USD", "EUR", d("0.9"), 2 * day, "ecb", receivedAtEpochMillis = 2 * day),
            FxObservation("USD", "EUR", d("0.5"), 50 * day, "ecb", receivedAtEpochMillis = 50 * day)
        )
        val result = flows(listOf(event(LedgerType.DEPOSIT, "100", 3 * day, currency = "USD")), fx)
        assertEquals(0, result.single().amount.compareTo(d("90")))
    }

    @Test fun reversedFlowsAndTradesAreNotOwnerFlows() {
        val result = flows(listOf(
            event(LedgerType.DEPOSIT, "500", day, id = "a"),
            event(LedgerType.WITHDRAWAL, "-500", 2 * day, id = "b", reverses = "a"),
            event(LedgerType.DEPOSIT, "300", 3 * day, id = "c")
        ))
        assertEquals(listOf(0), result.map { it.amount.compareTo(d("300")) })
    }

    @Test fun flowsAfterTheValuationInstantAreLeftOut() {
        val result = flows(listOf(event(LedgerType.DEPOSIT, "10", 101 * day)), valuationAt = 100 * day)
        assertEquals(emptyList<PortfolioCashFlow>(), result)
    }

    @Test fun aMissingRateFailsClosedInsteadOfGuessing() {
        val failure = assertThrows(LedgerException::class.java) {
            flows(listOf(event(LedgerType.DEPOSIT, "100", day, currency = "USD")))
        }
        assertEquals("Missing fresh FX observation for USD/EUR at $day", failure.message)
    }
}
