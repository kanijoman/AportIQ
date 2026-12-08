package com.aportiq.app

import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.data.PaperQuoteTarget
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSubmission
import com.aportiq.core.domain.BrokerCancellationResult
import com.aportiq.core.domain.PaperBroker
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperMarketDataSource

/**
 * Coordinates the only permitted paper-order path: approved proposal -> local
 * simulator -> durable order/fills/ledger -> durable simulator snapshot.
 */
class PaperTradingSession(
    private val portfolioId: String,
    private val accountId: String,
    private val broker: PaperBroker,
    private val repository: PaperTradingRepository,
    private val persistence: PaperBrokerPersistence,
    private val marketDataSource: PaperMarketDataSource,
    private val policy: PaperExecutionPolicy,
    private val nowEpochMillis: () -> Long
) {
    suspend fun submitApprovedProposal(
        proposalId: String,
        target: PaperQuoteTarget,
        request: BrokerOrderRequest
    ): BrokerOrderSubmission {
        require(request.accountId == accountId) { "Request account does not match this paper session" }
        require(target.instrumentId == request.instrumentId) { "Quote target does not match the order instrument" }
        val quote = marketDataSource.quoteFor(request.instrumentId)
            ?: throw IllegalStateException("No current quote is available for the approved proposal")
        val currentQuotePayload = PaperQuoteApprovalCodec.encode(target, quote, policy)
        val submission = repository.submitApprovedProposal(
            proposalId = proposalId,
            broker = broker,
            request = request,
            listingId = target.listingId,
            currentQuotePayload = currentQuotePayload,
            encodeRequest = PaperBrokerStateCodec::encodeRequestPayload,
            encodeOrder = PaperBrokerStateCodec::encodeOrderPayload,
            nowEpochMillis = nowEpochMillis()
        )
        if (submission is BrokerOrderSubmission.Accepted) {
            // Persist the simulator image before ledger synchronization. If the
            // process stops afterwards, recovery can replay fills idempotently.
            persistence.persist(portfolioId, accountId, broker, nowEpochMillis())
            repository.synchronizeOrder(
                proposalId = proposalId,
                broker = broker,
                order = submission.order,
                encodeOrder = PaperBrokerStateCodec::encodeOrderPayload,
                nowEpochMillis = nowEpochMillis()
            )
        }
        return submission
    }

    suspend fun cancelOrder(orderId: String): BrokerCancellationResult {
        val result = broker.cancelOrder(orderId)
        if (result is BrokerCancellationResult.Cancelled) {
            val persisted = repository.ordersForPortfolio(portfolioId)
                .singleOrNull { it.id == result.order.brokerOrderId }
                ?: throw IllegalStateException("Paper order has no persisted proposal")
            persistence.persist(portfolioId, accountId, broker, nowEpochMillis())
            repository.synchronizeOrder(
                proposalId = persisted.proposalId,
                broker = broker,
                order = result.order,
                encodeOrder = PaperBrokerStateCodec::encodeOrderPayload,
                nowEpochMillis = nowEpochMillis()
            )
        }
        return result
    }

    /** Processes resting DAY/GTC orders against the latest injected local quotes. */
    suspend fun processPendingOrders() = broker.processPendingOrders().also { updated ->
        if (updated.isNotEmpty()) {
            persistence.persist(portfolioId, accountId, broker, nowEpochMillis())
            val persistedOrders = repository.ordersForPortfolio(portfolioId)
            updated.forEach { order ->
                val persisted = persistedOrders.singleOrNull { it.id == order.brokerOrderId }
                    ?: throw IllegalStateException("Updated paper order has no persisted proposal")
                repository.synchronizeOrder(
                    proposalId = persisted.proposalId,
                    broker = broker,
                    order = order,
                    encodeOrder = PaperBrokerStateCodec::encodeOrderPayload,
                    nowEpochMillis = nowEpochMillis()
                )
            }
        }
    }

    /**
     * Run immediately after restoring the broker snapshot. Replays fills into
     * the ledger idempotently and fails closed if Room has an order missing
     * from the restored simulator image.
     */
    suspend fun recoverLedgerFromRestoredState() {
        val simulatorOrders = broker.listOrders(accountId).associateBy { it.brokerOrderId }
        val persistedOrders = repository.ordersForPortfolio(portfolioId)
            .filter { it.brokerAccountId == accountId }
        persistedOrders.forEach { persisted ->
            val order = simulatorOrders[persisted.id]
                ?: throw IllegalStateException(
                    "Persisted paper order ${persisted.id} is missing from the restored simulator snapshot"
                )
            repository.synchronizeOrder(
                proposalId = persisted.proposalId,
                broker = broker,
                order = order,
                encodeOrder = PaperBrokerStateCodec::encodeOrderPayload,
                nowEpochMillis = nowEpochMillis()
            )
        }
        persistence.persist(portfolioId, accountId, broker, nowEpochMillis())
    }
}
