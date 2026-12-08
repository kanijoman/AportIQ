package com.aportiq.core.data

import com.aportiq.core.domain.BrokerExecution
import com.aportiq.core.domain.BrokerPort
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSubmission
import com.aportiq.core.domain.BrokerOrder
import java.util.UUID

/**
 * Durable boundary around paper-only orders. Submission itself remains in the
 * caller's explicitly injected BrokerPort; only a paper-capable implementation
 * may be used. Approval is persisted before any order can be recorded.
 */
class PaperTradingRepository(private val dao: PortfolioDao) {
    suspend fun saveBrokerState(
        portfolioId: String,
        accountId: String,
        schemaVersion: Int,
        payload: String,
        updatedAtEpochMillis: Long
    ) {
        require(portfolioId.isNotBlank() && accountId.isNotBlank()) { "Portfolio and account IDs are required" }
        require(schemaVersion > 0 && payload.isNotBlank() && updatedAtEpochMillis >= 0L) {
            "A versioned non-empty broker state and valid timestamp are required"
        }
        require(dao.getPortfolio(portfolioId) != null) { "Unknown portfolio" }
        require(dao.isBrokerAccountLinked(portfolioId, accountId)) { "Paper account is not linked to portfolio" }
        dao.savePaperTradingState(PaperTradingStateEntity(accountId, portfolioId, schemaVersion, payload, updatedAtEpochMillis))
    }

    suspend fun restoreBrokerState(portfolioId: String, accountId: String): PaperTradingStateEntity? {
        require(portfolioId.isNotBlank() && accountId.isNotBlank())
        val state = dao.getPaperTradingState(accountId) ?: return null
        require(state.portfolioId == portfolioId) { "Paper account state belongs to another portfolio" }
        require(dao.isBrokerAccountLinked(portfolioId, accountId)) { "Paper account is no longer linked to portfolio" }
        return state
    }

    suspend fun proposeOrder(
        portfolioId: String,
        accountId: String,
        instrumentId: String,
        listingId: String,
        requestPayload: String,
        nowEpochMillis: Long,
        proposalId: String = UUID.randomUUID().toString()
    ): PaperOrderProposalEntity {
        require(proposalId.isNotBlank() && portfolioId.isNotBlank() && accountId.isNotBlank() &&
            instrumentId.isNotBlank() && listingId.isNotBlank() && requestPayload.isNotBlank() &&
            nowEpochMillis >= 0L
        ) { "Proposal identity, request and timestamp are required" }
        require(dao.getPortfolio(portfolioId) != null) { "Unknown portfolio" }
        require(dao.isBrokerAccountLinked(portfolioId, accountId)) { "Broker account is not linked to portfolio" }
        require(dao.getInstrument(instrumentId) != null) { "Unknown instrument" }
        val listing = dao.getListing(listingId) ?: throw IllegalArgumentException("Unknown listing")
        require(listing.instrumentId == instrumentId) { "Listing does not belong to instrument" }
        val proposal = PaperOrderProposalEntity(
            id = proposalId, portfolioId = portfolioId, brokerAccountId = accountId,
            instrumentId = instrumentId, listingId = listingId, requestPayload = requestPayload,
            status = "PENDING", createdAtEpochMillis = nowEpochMillis
        )
        dao.insertPaperProposal(proposal)
        return proposal
    }

    suspend fun approveProposal(
        proposalId: String,
        approver: String,
        nowEpochMillis: Long,
        approvedQuotePayload: String,
        note: String? = null
    ): PaperOrderProposalEntity {
        require(approver.isNotBlank() && nowEpochMillis >= 0L) { "A named approver and valid timestamp are required" }
        require(approvedQuotePayload.isNotBlank()) { "A current quote snapshot is required for approval" }
        val existing = dao.getPaperProposal(proposalId)
            ?: throw IllegalArgumentException("Unknown proposal")
        when (existing.status) {
            "PENDING" -> require(dao.decidePaperProposal(
                proposalId, "APPROVED", nowEpochMillis, approver.trim(), note, approvedQuotePayload
            ) == 1) { "Proposal could not be approved" }
            "APPROVED" -> {
                require(dao.getPaperOrderForProposal(proposalId) == null) {
                    "A submitted proposal cannot be reapproved against a different quote"
                }
                require(nowEpochMillis >= (existing.decidedAtEpochMillis ?: 0L)) {
                    "Approval timestamp cannot move backwards"
                }
                val auditNote = listOf(
                    existing.decisionNote?.takeIf { it.isNotBlank() },
                    note?.takeIf { it.isNotBlank() } ?: "Quote and cost policy reapproved"
                ).filterNotNull().joinToString(" | ")
                require(dao.renewApprovedPaperProposal(
                    proposalId, nowEpochMillis, approver.trim(), auditNote, approvedQuotePayload
                ) == 1) { "Approved proposal could not be renewed" }
            }
            else -> throw IllegalArgumentException("Rejected proposal cannot be approved")
        }
        return requireNotNull(dao.getPaperProposal(proposalId))
    }

    suspend fun rejectProposal(
        proposalId: String,
        approver: String,
        nowEpochMillis: Long,
        note: String
    ): PaperOrderProposalEntity {
        require(approver.isNotBlank() && note.isNotBlank() && nowEpochMillis >= 0L) {
            "A named approver, reason and valid timestamp are required"
        }
        require(dao.decidePaperProposal(proposalId, "REJECTED", nowEpochMillis, approver.trim(), note.trim(), null) == 1) {
            "Proposal does not exist or has already been decided"
        }
        return requireNotNull(dao.getPaperProposal(proposalId))
    }

    suspend fun persistApprovedOrder(
        proposalId: String,
        order: BrokerOrder,
        encodedOrder: String,
        nowEpochMillis: Long
    ): PaperOrderRecordEntity {
        val proposal = dao.getPaperProposal(proposalId) ?: throw IllegalArgumentException("Unknown proposal")
        require(proposal.status == "APPROVED" && !proposal.decidedBy.isNullOrBlank() &&
            !proposal.approvedQuotePayload.isNullOrBlank()
        ) {
            "Human approval and an approved quote snapshot are required before submitting a paper order"
        }
        require(encodedOrder.isNotBlank() && nowEpochMillis >= 0L) { "Order payload and timestamp are required" }
        require(order.accountId == proposal.brokerAccountId &&
            order.instrumentId == proposal.instrumentId &&
            order.clientOrderId.isNotBlank()
        ) { "Broker order does not match the approved proposal" }
        val existing = dao.getPaperOrderForProposal(proposalId)
        if (existing != null) {
            require(existing.id == order.brokerOrderId && existing.clientOrderId == order.clientOrderId) {
                "Approved proposal already has a different broker order"
            }
            require(nowEpochMillis >= existing.updatedAtEpochMillis) { "Order update timestamp cannot move backwards" }
            dao.updatePaperOrder(existing.id, encodedOrder, order.status.name, nowEpochMillis)
            return existing.copy(orderPayload = encodedOrder, status = order.status.name, updatedAtEpochMillis = nowEpochMillis)
        }
        val record = PaperOrderRecordEntity(
            id = order.brokerOrderId, proposalId = proposalId, portfolioId = proposal.portfolioId,
            brokerAccountId = proposal.brokerAccountId, clientOrderId = order.clientOrderId,
            orderPayload = encodedOrder, status = order.status.name,
            createdAtEpochMillis = order.submittedAtEpochMillis, updatedAtEpochMillis = nowEpochMillis
        )
        dao.insertPaperOrder(record)
        return record
    }

    /**
     * The only submission entry point in this repository. It refuses live or
     * ambiguous broker implementations and resolves client-order idempotency
     * before attempting a new submission.
     */
    suspend fun validateApprovedRequest(proposalId: String, encodedRequest: String) {
        require(encodedRequest.isNotBlank()) { "Encoded order request is required" }
        val proposal = dao.getPaperProposal(proposalId)
            ?: throw IllegalArgumentException("Unknown proposal")
        require(proposal.status == "APPROVED" && !proposal.decidedBy.isNullOrBlank()) {
            "Human approval is required before submission"
        }
        require(proposal.requestPayload == encodedRequest) {
            "Submitted order differs from the exact request approved by the user"
        }
    }

    suspend fun validateApprovedQuote(proposalId: String, currentQuotePayload: String) {
        require(currentQuotePayload.isNotBlank()) { "Current quote snapshot is required" }
        val proposal = dao.getPaperProposal(proposalId)
            ?: throw IllegalArgumentException("Unknown proposal")
        require(proposal.status == "APPROVED" && !proposal.decidedBy.isNullOrBlank()) {
            "Human approval is required before quote validation"
        }
        require(proposal.approvedQuotePayload == currentQuotePayload) {
            "Current quote differs from the quote explicitly approved by the user; approval must be renewed"
        }
    }

    suspend fun submitApprovedProposal(
        proposalId: String,
        broker: BrokerPort,
        request: BrokerOrderRequest,
        listingId: String,
        currentQuotePayload: String,
        encodeRequest: (BrokerOrderRequest) -> String,
        encodeOrder: (BrokerOrder) -> String,
        nowEpochMillis: Long
    ): BrokerOrderSubmission {
        val proposal = dao.getPaperProposal(proposalId)
            ?: throw IllegalArgumentException("Unknown proposal")
        validateApprovedRequest(proposalId, encodeRequest(request))
        validateApprovedQuote(proposalId, currentQuotePayload)
        require(listingId == proposal.listingId) { "Quote listing does not match the approved proposal" }
        require(request.accountId == proposal.brokerAccountId &&
            request.instrumentId == proposal.instrumentId
        ) { "Order request does not match the approved proposal" }
        val capabilities = broker.capabilities()
        require(capabilities.paperTrading && !capabilities.liveTrading) {
            "Only a paper-only broker implementation may submit an approved paper proposal"
        }
        val existing = broker.findOrderByClientOrderId(request.accountId, request.clientOrderId)
        val submission = if (existing != null) {
            BrokerOrderSubmission.Accepted(existing)
        } else {
            broker.submitOrder(request)
        }
        if (submission is BrokerOrderSubmission.Accepted) {
            persistApprovedOrder(proposalId, submission.order, encodeOrder(submission.order), nowEpochMillis)
        }
        return submission
    }

    suspend fun recordExecution(
        orderId: String,
        execution: BrokerExecution
    ): Boolean {
        val order = dao.getPaperOrder(orderId) ?: throw IllegalArgumentException("Unknown persisted paper order")
        val proposal = dao.getPaperProposal(order.proposalId) ?: throw IllegalArgumentException("Unknown proposal")
        require(execution.brokerOrderId == orderId && execution.accountId == order.brokerAccountId) {
            "Execution does not belong to persisted order/account"
        }
        val ledger = PaperExecutionLedgerMapper.toLedgerEvent(
            execution, order.portfolioId, proposal.listingId
        )
        val record = PaperExecutionRecordEntity(
            executionId = execution.executionId, orderId = orderId,
            portfolioId = order.portfolioId, brokerAccountId = order.brokerAccountId,
            instrumentId = execution.instrumentId, listingId = proposal.listingId,
            side = execution.side.name, quantity = execution.quantity.toPlainString(),
            price = execution.price.toPlainString(), fee = execution.fee.toPlainString(),
            currency = execution.currency, executedAtEpochMillis = execution.executedAtEpochMillis,
            ledgerEventId = ledger.id
        )
        return dao.appendPaperExecutionAndLedger(record, ledger)
    }

    /** Persists the latest broker order state and imports all its executions exactly once. */
    suspend fun synchronizeOrder(
        proposalId: String,
        broker: BrokerPort,
        order: BrokerOrder,
        encodeOrder: (BrokerOrder) -> String,
        nowEpochMillis: Long
    ): List<Boolean> {
        val capabilities = broker.capabilities()
        require(capabilities.paperTrading && !capabilities.liveTrading) {
            "Only a paper-only broker may synchronize paper executions"
        }
        persistApprovedOrder(proposalId, order, encodeOrder(order), nowEpochMillis)
        return broker.listExecutions(order.accountId)
            .filter { it.brokerOrderId == order.brokerOrderId }
            .sortedWith(compareBy<BrokerExecution> { it.executedAtEpochMillis }.thenBy { it.executionId })
            .map { recordExecution(order.brokerOrderId, it) }
    }

    suspend fun proposalsForPortfolio(portfolioId: String): List<PaperOrderProposalEntity> =
        dao.getPaperProposalsForPortfolio(portfolioId)

    suspend fun ordersForPortfolio(portfolioId: String): List<PaperOrderRecordEntity> =
        dao.getPaperOrdersForPortfolio(portfolioId)

    suspend fun executionsForPortfolio(portfolioId: String): List<PaperExecutionRecordEntity> =
        dao.getPaperExecutionsForPortfolio(portfolioId)

    suspend fun executionsForOrder(orderId: String): List<PaperExecutionRecordEntity> =
        dao.getPaperExecutionsForOrder(orderId)
}
