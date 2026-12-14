package com.aportiq.core.data

import com.aportiq.core.domain.BrokerExecution
import com.aportiq.core.domain.BrokerPort
import com.aportiq.core.domain.ApprovalMarket
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSubmission
import com.aportiq.core.domain.BrokerOrder
import com.aportiq.core.domain.ExecutionAuditEvent
import com.aportiq.core.domain.ExecutionAuditEventType
import com.aportiq.core.domain.ExecutionAuditOutcome
import com.aportiq.core.domain.PreTradeDecisionRecord
import java.util.UUID

/**
 * Durable boundary around paper-only orders. Submission itself remains in the
 * caller's explicitly injected BrokerPort; only a paper-capable implementation
 * may be used. Approval is persisted before any order can be recorded, and only
 * when the latest pre-trade decision approves that exact payload (#294).
 */
class PaperTradingRepository(
    private val dao: PortfolioDao,
    private val decisions: PreTradeDecisionDao,
    private val transactions: TransactionRunner
) {
    private val auditRepository = ExecutionAuditRepository(dao)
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
        require(dao.getBrokerAccount(accountId)?.mode == BrokerAccountMode.PAPER) {
            "Paper orders need a PAPER broker account"
        }
        require(dao.getInstrument(instrumentId) != null) { "Unknown instrument" }
        val listing = dao.getListing(listingId) ?: throw IllegalArgumentException("Unknown listing")
        require(listing.instrumentId == instrumentId) { "Listing does not belong to instrument" }
        val proposal = PaperOrderProposalEntity(
            id = proposalId, portfolioId = portfolioId, brokerAccountId = accountId,
            instrumentId = instrumentId, listingId = listingId, requestPayload = requestPayload,
            status = "PENDING", createdAtEpochMillis = nowEpochMillis
        )
        // The proposal and its audit record commit together (#214).
        transactions.inTransaction {
            dao.insertPaperProposal(proposal)
            recordAudit(
                portfolioId = portfolioId,
                accountId = accountId,
                proposalId = proposalId,
                eventType = ExecutionAuditEventType.PROPOSAL_CREATED,
                outcome = ExecutionAuditOutcome.INFO,
                occurredAtEpochMillis = nowEpochMillis
            )
        }
        return proposal
    }

    suspend fun approveProposal(
        proposalId: String,
        approver: String,
        nowEpochMillis: Long,
        note: String? = null
    ): PaperOrderProposalEntity {
        require(approver.isNotBlank() && nowEpochMillis >= 0L) { "A named approver and valid timestamp are required" }
        // One transaction: no decision can be recorded between the check and the approval it guards.
        return transactions.inTransaction {
            val pending = dao.getPaperProposal(proposalId) ?: throw IllegalArgumentException("Unknown proposal")
            requireAuthorizingDecision(pending, nowEpochMillis)
            require(dao.decidePaperProposal(proposalId, "APPROVED", nowEpochMillis, approver.trim(), note) == 1) {
                "Proposal does not exist or has already been decided"
            }
            val decided = requireNotNull(dao.getPaperProposal(proposalId))
            recordAudit(
                portfolioId = decided.portfolioId,
                accountId = decided.brokerAccountId,
                proposalId = decided.id,
                eventType = ExecutionAuditEventType.PROPOSAL_APPROVED,
                outcome = ExecutionAuditOutcome.SUCCEEDED,
                occurredAtEpochMillis = nowEpochMillis
            )
            decided
        }
    }

    private suspend fun requireAuthorizingDecision(
        proposal: PaperOrderProposalEntity,
        nowEpochMillis: Long,
        market: ApprovalMarket? = null,
        checkMarket: Boolean = false
    ) {
        val digest = PreTradeDecisionRecord.payloadDigest(proposal.requestPayload)
        val latest = decisions.latestFor(proposal.id)?.toDomain()
        require(latest?.authorizes(proposal.id, digest, nowEpochMillis) == true) {
            "The latest pre-trade decision does not approve this exact proposal payload"
        }
        if (checkMarket) {
            // #246: the approval also covers the quote and costs it was judged with.
            val denial = requireNotNull(latest).marketDenial(market)
            require(denial == null) { "The market changed since the pre-trade decision: $denial" }
        }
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
        return transactions.inTransaction {
            val decidedRows = dao.decidePaperProposal(
                proposalId, "REJECTED", nowEpochMillis, approver.trim(), note.trim()
            )
            require(decidedRows == 1) {
                "Proposal does not exist or has already been decided"
            }
            val decided = requireNotNull(dao.getPaperProposal(proposalId))
            recordAudit(
                portfolioId = decided.portfolioId,
                accountId = decided.brokerAccountId,
                proposalId = decided.id,
                eventType = ExecutionAuditEventType.PROPOSAL_REJECTED,
                outcome = ExecutionAuditOutcome.REJECTED,
                occurredAtEpochMillis = nowEpochMillis,
                reasonCodes = listOf("HUMAN_REJECTION")
            )
            decided
        }
    }

    suspend fun persistApprovedOrder(
        proposalId: String,
        order: BrokerOrder,
        encodedOrder: String,
        nowEpochMillis: Long
    ): PaperOrderRecordEntity {
        val proposal = dao.getPaperProposal(proposalId) ?: throw IllegalArgumentException("Unknown proposal")
        require(proposal.status == "APPROVED" && !proposal.decidedBy.isNullOrBlank()) {
            "Human approval is required before submitting a paper order"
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

    /**
     * Validates approval and submits to the in-memory paper broker without
     * writing order/ledger rows. PaperTradingSession persists the broker
     * snapshot first, then synchronizes the durable order and fills. This
     * ordering lets restart recovery replay a snapshot captured before ledger
     * synchronization.
     */
    suspend fun submitApprovedProposalToBroker(
        proposalId: String,
        broker: BrokerPort,
        request: BrokerOrderRequest,
        encodeRequest: (BrokerOrderRequest) -> String,
        nowEpochMillis: Long,
        market: ApprovalMarket?
    ): BrokerOrderSubmission {
        val proposal = dao.getPaperProposal(proposalId)
            ?: throw IllegalArgumentException("Unknown proposal")
        validateApprovedRequest(proposalId, encodeRequest(request))
        require(request.accountId == proposal.brokerAccountId &&
            request.instrumentId == proposal.instrumentId
        ) { "Order request does not match the approved proposal" }
        val listing = dao.getListing(proposal.listingId)
            ?: throw IllegalArgumentException("Approved proposal listing no longer exists")
        require(listing.instrumentId == proposal.instrumentId &&
            listing.tradingCurrency == request.currency
        ) { "Order currency or instrument does not match the approved listing" }
        val capabilities = broker.capabilities()
        require(capabilities.paperTrading && !capabilities.liveTrading) {
            "Only a paper-only broker implementation may submit an approved paper proposal"
        }
        val existing = broker.findOrderByClientOrderId(request.accountId, request.clientOrderId)
        val submission = if (existing != null) {
            // Recovery of an order the broker already holds: no new risk is taken, so no new decision is needed.
            BrokerOrderSubmission.Accepted(existing)
        } else {
            // A new order needs a decision that still authorizes it: a retry after it expired, or an approval from
            // before #294, is evaluated again first.
            requireAuthorizingDecision(proposal, nowEpochMillis, market, checkMarket = true)
            broker.submitOrder(request)
        }
        when (submission) {
            is BrokerOrderSubmission.Accepted -> recordAudit(
                portfolioId = proposal.portfolioId,
                accountId = proposal.brokerAccountId,
                proposalId = proposal.id,
                orderId = submission.order.brokerOrderId,
                eventType = ExecutionAuditEventType.ORDER_SUBMITTED,
                outcome = ExecutionAuditOutcome.SUCCEEDED,
                occurredAtEpochMillis = submission.order.submittedAtEpochMillis
            )
            is BrokerOrderSubmission.Rejected -> recordAudit(
                portfolioId = proposal.portfolioId,
                accountId = proposal.brokerAccountId,
                proposalId = proposal.id,
                eventType = ExecutionAuditEventType.ORDER_SUBMITTED,
                outcome = ExecutionAuditOutcome.REJECTED,
                occurredAtEpochMillis = System.currentTimeMillis(),
                reasonCodes = listOf("BROKER_REJECTED_${submission.reason.category.name}")
            )
            is BrokerOrderSubmission.Unknown -> recordAudit(
                portfolioId = proposal.portfolioId,
                accountId = proposal.brokerAccountId,
                proposalId = proposal.id,
                eventType = ExecutionAuditEventType.ORDER_SUBMITTED,
                outcome = ExecutionAuditOutcome.FAILED,
                occurredAtEpochMillis = System.currentTimeMillis(),
                reasonCodes = listOf("BROKER_RESULT_UNKNOWN")
            )
        }
        return submission
    }

    /** Compatibility entry point for callers that need immediate order persistence. */
    suspend fun submitApprovedProposal(
        proposalId: String,
        broker: BrokerPort,
        request: BrokerOrderRequest,
        encodeRequest: (BrokerOrderRequest) -> String,
        encodeOrder: (BrokerOrder) -> String,
        nowEpochMillis: Long,
        market: ApprovalMarket?
    ): BrokerOrderSubmission {
        val submission = submitApprovedProposalToBroker(
            proposalId = proposalId,
            broker = broker,
            request = request,
            encodeRequest = encodeRequest,
            nowEpochMillis = nowEpochMillis,
            market = market
        )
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
        // The fill, its ledger event and its audit record commit together (#214).
        return transactions.inTransaction {
            val appended = dao.appendPaperExecutionAndLedger(record, ledger)
            if (appended) {
                recordAudit(
                    portfolioId = order.portfolioId,
                    accountId = order.brokerAccountId,
                    proposalId = proposal.id,
                    orderId = orderId,
                    executionId = execution.executionId,
                    eventType = ExecutionAuditEventType.FILL_RECORDED,
                    outcome = ExecutionAuditOutcome.SUCCEEDED,
                    occurredAtEpochMillis = execution.executedAtEpochMillis
                )
            }
            appended
        }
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

    private suspend fun recordAudit(
        portfolioId: String,
        accountId: String?,
        proposalId: String?,
        orderId: String? = null,
        executionId: String? = null,
        eventType: ExecutionAuditEventType,
        outcome: ExecutionAuditOutcome,
        occurredAtEpochMillis: Long,
        reasonCodes: List<String> = emptyList()
    ) {
        val correlationId = proposalId ?: orderId ?: executionId
            ?: throw IllegalArgumentException("Execution audit event requires a correlation identity")
        auditRepository.appendNext(
            ExecutionAuditEvent(
                eventId = UUID.randomUUID().toString(),
                sequenceNumber = 1L,
                correlationId = correlationId,
                portfolioId = portfolioId,
                brokerAccountId = accountId,
                proposalId = proposalId,
                orderId = orderId,
                executionId = executionId,
                eventType = eventType,
                outcome = outcome,
                occurredAtEpochMillis = occurredAtEpochMillis.coerceAtLeast(0L),
                reasonCodes = reasonCodes,
                sourceId = "aportiq-paper"
            )
        )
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
