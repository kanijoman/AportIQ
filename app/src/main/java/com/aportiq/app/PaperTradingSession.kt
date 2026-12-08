package com.aportiq.app

import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSubmission
import com.aportiq.core.domain.BrokerCancellationResult
import com.aportiq.core.domain.PaperBroker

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
    private val nowEpochMillis: () -> Long
) {
    suspend fun submitApprovedProposal(
        proposalId: String,
        request: BrokerOrderRequest
    ): BrokerOrderSubmission {
        require(request.accountId == accountId) { "Request account does not match this paper session" }
        val submission = repository.submitApprovedProposal(
            proposalId = proposalId,
            broker = broker,
            request = request,
            encodeOrder = PaperBrokerStateCodec::encodeOrderPayload,
            nowEpochMillis = nowEpochMillis()
        )
        if (submission is BrokerOrderSubmission.Accepted) {
            repository.synchronizeOrder(
                proposalId = proposalId,
                broker = broker,
                order = submission.order,
                encodeOrder = PaperBrokerStateCodec::encodeOrderPayload,
                nowEpochMillis = nowEpochMillis()
            )
            persistence.persist(portfolioId, accountId, broker, nowEpochMillis())
        }
        return submission
    }

    suspend fun cancelOrder(orderId: String): BrokerCancellationResult {
        val result = broker.cancelOrder(orderId)
        if (result is BrokerCancellationResult.Cancelled) {
            val persisted = repository.ordersForPortfolio(portfolioId)
                .singleOrNull { it.id == result.order.brokerOrderId }
                ?: throw IllegalStateException("Paper order has no persisted proposal")
            repository.synchronizeOrder(
                proposalId = persisted.proposalId,
                broker = broker,
                order = result.order,
                encodeOrder = PaperBrokerStateCodec::encodeOrderPayload,
                nowEpochMillis = nowEpochMillis()
            )
            persistence.persist(portfolioId, accountId, broker, nowEpochMillis())
        }
        return result
    }

    /** Processes resting DAY/GTC orders against the latest injected local quotes. */
    suspend fun processPendingOrders() = broker.processPendingOrders().also { updated ->
        if (updated.isNotEmpty()) {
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
            persistence.persist(portfolioId, accountId, broker, nowEpochMillis())
        }
    }
}
