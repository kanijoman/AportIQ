package com.aportiq.core.domain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class BrokerPortContractTest {
    private val broker = FakeBroker()

    @Test fun capabilitiesAreExplicitAndPaperBrokerCannotSubmitLiveOrders() = runBlocking {
        val c = broker.capabilities()
        assertTrue(c.paperTrading); assertFalse(c.liveTrading)
        assertFalse(c.supportsFractionalQuantity); assertEquals(0, broker.liveSubmissionAttempts)
    }

    @Test fun repeatedClientOrderIdReturnsSameOrderWithoutDuplicatingSubmission() = runBlocking {
        val request = validOrder()
        assertEquals(broker.submitOrder(request), broker.submitOrder(request))
        assertEquals(1, broker.submissionCount)
    }

    @Test fun reusingClientOrderIdWithDifferentPayloadIsRejected() = runBlocking {
        broker.submitOrder(validOrder())
        val result = broker.submitOrder(validOrder().copy(quantity = BigDecimal("3")))
        assertTrue(result is BrokerOrderSubmission.Rejected)
        assertEquals(BrokerErrorCategory.IDEMPOTENCY_CONFLICT, (result as BrokerOrderSubmission.Rejected).reason.category)
        assertEquals(1, broker.submissionCount)
    }

    @Test fun sameClientOrderIdIsScopedToBrokerAccount() = runBlocking {
        val first = broker.submitOrder(validOrder()) as BrokerOrderSubmission.Accepted
        val second = broker.submitOrder(validOrder().copy(accountId = "other-account")) as BrokerOrderSubmission.Accepted
        assertNotEquals(first.order.brokerOrderId, second.order.brokerOrderId)
        assertEquals(first.order, broker.findOrderByClientOrderId("paper-account", "client-1"))
        assertEquals(second.order, broker.findOrderByClientOrderId("other-account", "client-1"))
        assertEquals(2, broker.submissionCount)
    }

    @Test fun cancellationIsIdempotentAndDoesNotPretendFilledOrderWasCancelled() = runBlocking {
        val accepted = broker.submitOrder(validOrder()) as BrokerOrderSubmission.Accepted
        val first = broker.cancelOrder(accepted.order.brokerOrderId)
        assertEquals(first, broker.cancelOrder(accepted.order.brokerOrderId))
        assertEquals(BrokerOrderStatus.CANCELLED, (first as BrokerCancellationResult.Cancelled).order.status)
        val filled = broker.submitOrder(validOrder("client-2")) as BrokerOrderSubmission.Accepted
        broker.markFilled(filled.order.brokerOrderId)
        val result = broker.cancelOrder(filled.order.brokerOrderId)
        assertTrue(result is BrokerCancellationResult.Rejected)
        assertEquals(BrokerOrderStatus.FILLED, (result as BrokerCancellationResult.Rejected).order.status)
    }

    @Test fun transportFailureAfterSubmissionIsReportedAsUnknownNotRejected() = runBlocking {
        broker.nextSubmissionOutcome = BrokerOrderSubmission.Unknown(
            "client-unknown", BrokerError(BrokerErrorCategory.TRANSIENT_NETWORK, "Connection lost after request")
        )
        val result = broker.submitOrder(validOrder("client-unknown"))
        assertTrue(result is BrokerOrderSubmission.Unknown)
        assertNotNull(broker.findOrderByClientOrderId("paper-account", "client-unknown"))
    }

    @Test fun retryAfterUnknownSubmissionResolvesExistingOrderWithoutDuplicate() = runBlocking {
        broker.nextSubmissionOutcome = BrokerOrderSubmission.Unknown(
            "client-ambiguous", BrokerError(BrokerErrorCategory.TRANSIENT_NETWORK, "Response lost")
        )
        val first = broker.submitOrder(validOrder("client-ambiguous"))
        val retry = broker.submitOrder(validOrder("client-ambiguous"))
        assertTrue(first is BrokerOrderSubmission.Unknown)
        assertTrue(retry is BrokerOrderSubmission.Accepted)
        assertEquals(1, broker.submissionCount)
        assertEquals(
            (retry as BrokerOrderSubmission.Accepted).order,
            broker.findOrderByClientOrderId("paper-account", "client-ambiguous")
        )
    }

    @Test fun listOrdersFiltersByAccountAndStatus() = runBlocking {
        val first = broker.submitOrder(validOrder()) as BrokerOrderSubmission.Accepted
        val second = broker.submitOrder(validOrder().copy(clientOrderId = "other-account-order", accountId = "other-account")) as BrokerOrderSubmission.Accepted
        broker.cancelOrder(first.order.brokerOrderId)
        assertEquals(listOf(first.order.brokerOrderId), broker.listOrders("paper-account", setOf(BrokerOrderStatus.CANCELLED)).map { it.brokerOrderId })
        assertEquals(listOf(second.order.brokerOrderId), broker.listOrders("other-account").map { it.brokerOrderId })
        assertTrue(broker.listOrders("paper-account", setOf(BrokerOrderStatus.FILLED)).isEmpty())
    }

    @Test fun unsupportedOperationsAreReportedThroughCapabilitiesAndTypedErrors() = runBlocking {
        val result = broker.replaceOrder("missing-order", BigDecimal("99"))
        assertTrue(result is BrokerReplaceResult.Rejected)
        assertEquals(BrokerErrorCategory.UNSUPPORTED_OPERATION, (result as BrokerReplaceResult.Rejected).error.category)
        assertNull(broker.findOrderByClientOrderId("paper-account", "not-found"))
    }

    @Test fun requestValidationRejectsMissingIdentifiersAndMalformedCurrency() {
        assertInvalid { validOrder().copy(clientOrderId = " ") }
        assertInvalid { validOrder().copy(accountId = " ") }
        assertInvalid { validOrder().copy(instrumentId = " ") }
        assertInvalid { validOrder().copy(currency = "eur") }
        assertInvalid { validOrder().copy(currency = "EURO") }
    }

    @Test fun requestValidationEnforcesOrderTypePriceRequirements() {
        assertInvalid { validOrder().copy(orderType = BrokerOrderType.MARKET) }
        assertInvalid { validOrder().copy(limitPrice = BigDecimal.ZERO) }
        assertInvalid { validOrder().copy(orderType = BrokerOrderType.STOP, limitPrice = null) }
        assertInvalid { validOrder().copy(orderType = BrokerOrderType.STOP, limitPrice = null, stopPrice = BigDecimal.ZERO) }
        val market = validOrder().copy(orderType = BrokerOrderType.MARKET, limitPrice = null)
        val stop = validOrder().copy(orderType = BrokerOrderType.STOP, limitPrice = null, stopPrice = BigDecimal("95"))
        assertEquals(BrokerOrderType.MARKET, market.orderType)
        assertEquals(0, stop.stopPrice!!.compareTo(BigDecimal("95")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidOrderCannotBeConstructed() { validOrder().copy(quantity = BigDecimal.ZERO) }

    private fun assertInvalid(block: () -> Any) {
        try {
            block()
            fail("Expected invalid broker order request to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected constructor validation.
        }
    }

    private fun validOrder(id: String = "client-1") = BrokerOrderRequest(
        clientOrderId = id, accountId = "paper-account", instrumentId = "instrument-1",
        side = BrokerOrderSide.BUY, orderType = BrokerOrderType.LIMIT,
        quantity = BigDecimal("2"), limitPrice = BigDecimal("100"),
        currency = "EUR", timeInForce = BrokerTimeInForce.DAY
    )
}

/** In-memory contract fake with no HTTP client, credentials, URL or live route. */
private class FakeBroker : BrokerPort {
    override val providerId = "aportiq-fake-paper"
    var submissionCount = 0
        private set
    var liveSubmissionAttempts = 0
        private set
    var nextSubmissionOutcome: BrokerOrderSubmission? = null
    private val requests = mutableMapOf<String, BrokerOrderRequest>()
    private val orders = mutableMapOf<String, BrokerOrder>()

    override suspend fun capabilities() = BrokerCapabilities(
        true, false, true, true, false, false, false,
        setOf(BrokerTimeInForce.DAY), setOf("EUR"), setOf("XETR")
    )
    override suspend fun listAccounts() = listOf(BrokerAccount("paper-account", "Fake paper account", "EUR", BrokerAccountStatus.ACTIVE))
    override suspend fun getAccountSnapshot(accountId: String): BrokerAccountSnapshot {
        require(accountId == "paper-account")
        return BrokerAccountSnapshot(accountId, 1L, emptyList(), emptyList())
    }
    override suspend fun listOrders(accountId: String, status: Set<BrokerOrderStatus>) =
        orders.values.filter { it.accountId == accountId && (status.isEmpty() || it.status in status) }
    override suspend fun findOrderByClientOrderId(accountId: String, clientOrderId: String) =
        orders.values.singleOrNull { it.accountId == accountId && it.clientOrderId == clientOrderId }

    override suspend fun submitOrder(request: BrokerOrderRequest): BrokerOrderSubmission {
        val key = "${request.accountId}:${request.clientOrderId}"
        val outcome = nextSubmissionOutcome.also { nextSubmissionOutcome = null }
        val previous = requests[key]
        if (previous != null) {
            if (previous != request) return BrokerOrderSubmission.Rejected(
                BrokerError(BrokerErrorCategory.IDEMPOTENCY_CONFLICT, "clientOrderId reused with different payload")
            )
            val existing = orders.values.single { it.accountId == request.accountId && it.clientOrderId == request.clientOrderId }
            return outcome ?: BrokerOrderSubmission.Accepted(existing)
        }
        requests[key] = request
        submissionCount++
        val order = BrokerOrder(
            "paper-order-$submissionCount", request.clientOrderId, request.accountId, request.instrumentId,
            request.side, request.orderType, request.quantity, BigDecimal.ZERO, request.limitPrice,
            request.stopPrice, request.currency, request.timeInForce, BrokerOrderStatus.ACCEPTED, 1L, 1L
        )
        orders[order.brokerOrderId] = order
        return outcome ?: BrokerOrderSubmission.Accepted(order)
    }

    override suspend fun cancelOrder(brokerOrderId: String): BrokerCancellationResult {
        val order = orders[brokerOrderId] ?: return BrokerCancellationResult.Unknown(
            brokerOrderId, BrokerError(BrokerErrorCategory.NOT_FOUND, "Order not found")
        )
        if (order.status == BrokerOrderStatus.CANCELLED) return BrokerCancellationResult.Cancelled(order)
        if (order.status in setOf(BrokerOrderStatus.FILLED, BrokerOrderStatus.REJECTED, BrokerOrderStatus.EXPIRED)) {
            return BrokerCancellationResult.Rejected(order, BrokerError(BrokerErrorCategory.PERMANENT, "Order is terminal"))
        }
        val cancelled = order.copy(status = BrokerOrderStatus.CANCELLED, updatedAtEpochMillis = 2L)
        orders[brokerOrderId] = cancelled
        return BrokerCancellationResult.Cancelled(cancelled)
    }

    override suspend fun replaceOrder(brokerOrderId: String, newLimitPrice: BigDecimal) =
        BrokerReplaceResult.Rejected(orders[brokerOrderId],
            BrokerError(BrokerErrorCategory.UNSUPPORTED_OPERATION, "Replacement unsupported by fake broker"))
    override suspend fun listExecutions(accountId: String, sinceEpochMillis: Long?) = emptyList<BrokerExecution>()
    override suspend fun reconcile(accountId: String) = BrokerReconciliation(
        accountId, 1L, getAccountSnapshot(accountId), emptyList(), true
    )
    fun markFilled(id: String) {
        val order = requireNotNull(orders[id])
        orders[id] = order.copy(status = BrokerOrderStatus.FILLED, filledQuantity = order.quantity, updatedAtEpochMillis = 3L)
    }
}
