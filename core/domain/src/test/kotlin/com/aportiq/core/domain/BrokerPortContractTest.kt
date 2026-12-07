package com.aportiq.core.domain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class BrokerPortContractTest {
    private val broker = FakeBroker()

    @Test
    fun capabilitiesAreExplicitAndPaperBrokerCannotSubmitLiveOrders() = runBlocking {
        val capabilities = broker.capabilities()
        assertTrue(capabilities.paperTrading)
        assertFalse(capabilities.liveTrading)
        assertFalse(capabilities.supportsFractionalQuantity)
        assertEquals(0, broker.liveSubmissionAttempts)
    }

    @Test
    fun repeatedClientOrderIdReturnsSameOrderWithoutDuplicatingSubmission() = runBlocking {
        val request = validOrder()
        val first = broker.submitOrder(request)
        val repeated = broker.submitOrder(request)

        assertEquals(first, repeated)
        assertEquals(1, broker.submissionCount)
    }

    @Test
    fun reusingClientOrderIdWithDifferentPayloadIsRejected() = runBlocking {
        broker.submitOrder(validOrder())
        val changed = validOrder().copy(quantity = BigDecimal("3"))

        val result = broker.submitOrder(changed)

        assertTrue(result is BrokerOrderSubmission.Rejected)
        assertEquals(BrokerErrorCategory.IDEMPOTENCY_CONFLICT, (result as BrokerOrderSubmission.Rejected).reason.category)
        assertEquals(1, broker.submissionCount)
    }

    @Test
    fun cancellationIsIdempotentAndDoesNotPretendFilledOrderWasCancelled() = runBlocking {
        val accepted = broker.submitOrder(validOrder()) as BrokerOrderSubmission.Accepted
        val first = broker.cancelOrder(accepted.order.brokerOrderId)
        val repeated = broker.cancelOrder(accepted.order.brokerOrderId)

        assertEquals(first, repeated)
        assertEquals(BrokerOrderStatus.CANCELLED, (first as BrokerCancellationResult.Cancelled).order.status)

        val filled = broker.submitOrder(validOrder("client-2")) as BrokerOrderSubmission.Accepted
        broker.markFilled(filled.order.brokerOrderId)
        val cannotCancel = broker.cancelOrder(filled.order.brokerOrderId)
        assertTrue(cannotCancel is BrokerCancellationResult.Rejected)
        assertEquals(BrokerOrderStatus.FILLED, (cannotCancel as BrokerCancellationResult.Rejected).order.status)
    }

    @Test
    fun transportFailureAfterSubmissionIsReportedAsUnknownNotRejected() = runBlocking {
        broker.nextSubmissionOutcome = BrokerOrderSubmission.Unknown(
            clientOrderId = "client-unknown",
            error = BrokerError(BrokerErrorCategory.TRANSIENT_NETWORK, "Connection lost after request")
        )
        val result = broker.submitOrder(validOrder("client-unknown"))

        assertTrue(result is BrokerOrderSubmission.Unknown)
        assertNotNull(broker.findOrderByClientOrderId("client-unknown"))
    }

    @Test
    fun unsupportedOperationsAreReportedThroughCapabilitiesAndTypedErrors() = runBlocking {
        val result = broker.replaceOrder("missing-order", BigDecimal("99"))
        assertTrue(result is BrokerReplaceResult.Rejected)
        assertEquals(BrokerErrorCategory.UNSUPPORTED_OPERATION, (result as BrokerReplaceResult.Rejected).error.category)
        assertNull(broker.findOrderByClientOrderId("not-found"))
    }

    private fun validOrder(clientOrderId: String = "client-1") = BrokerOrderRequest(
        clientOrderId = clientOrderId,
        accountId = "paper-account",
        instrumentId = "instrument-1",
        side = BrokerOrderSide.BUY,
        orderType = BrokerOrderType.LIMIT,
        quantity = BigDecimal("2"),
        limitPrice = BigDecimal("100"),
        currency = "EUR",
        timeInForce = BrokerTimeInForce.DAY
    )
}
