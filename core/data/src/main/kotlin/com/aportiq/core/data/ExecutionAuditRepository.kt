package com.aportiq.core.data

import com.aportiq.core.domain.ExecutionAuditEvent
import com.aportiq.core.domain.ExecutionAuditEventType
import com.aportiq.core.domain.ExecutionAuditOutcome
import com.aportiq.core.domain.ExecutionAuditEventValidator

/**
 * Append-only persistence boundary for execution decisions and broker lifecycle
 * facts. Sequence allocation and insert are performed atomically by Room.
 */
class ExecutionAuditRepository(private val dao: PortfolioDao) {
    suspend fun append(event: ExecutionAuditEvent): Boolean {
        ExecutionAuditEventValidator.validate(event)
        return dao.appendExecutionAuditEvent(event.toEntity())
    }

    /**
     * Allocates the next portfolio sequence and appends the event in one Room
     * transaction (#214), so concurrent writers never reuse or skip a position.
     * Call it inside the transaction of the business row it audits.
     */
    suspend fun appendNext(event: ExecutionAuditEvent): ExecutionAuditEvent {
        ExecutionAuditEventValidator.validate(event)
        return dao.appendNextExecutionAuditEvent(event.toEntity()).toDomain()
    }

    suspend fun eventsForPortfolio(portfolioId: String): List<ExecutionAuditEvent> {
        require(portfolioId.isNotBlank()) { "Portfolio ID is required" }
        return dao.getExecutionAuditEventsForPortfolio(portfolioId).map { it.toDomain() }
    }

    suspend fun eventsForCorrelation(correlationId: String): List<ExecutionAuditEvent> {
        require(correlationId.isNotBlank()) { "Correlation ID is required" }
        return dao.getExecutionAuditEventsForCorrelation(correlationId).map { it.toDomain() }
    }

    private fun ExecutionAuditEvent.toEntity() = ExecutionAuditEventEntity(
        eventId = eventId,
        sequenceNumber = sequenceNumber,
        correlationId = correlationId,
        portfolioId = portfolioId,
        brokerAccountId = brokerAccountId,
        proposalId = proposalId,
        orderId = orderId,
        executionId = executionId,
        eventType = eventType.name,
        outcome = outcome.name,
        occurredAtEpochMillis = occurredAtEpochMillis,
        reasonCodes = reasonCodes.joinToString("|"),
        riskProfileId = riskProfileId,
        riskProfileVersion = riskProfileVersion,
        sourceId = sourceId
    )

    private fun ExecutionAuditEventEntity.toDomain() = ExecutionAuditEvent(
        eventId = eventId,
        sequenceNumber = sequenceNumber,
        correlationId = correlationId,
        portfolioId = portfolioId,
        brokerAccountId = brokerAccountId,
        proposalId = proposalId,
        orderId = orderId,
        executionId = executionId,
        eventType = ExecutionAuditEventType.valueOf(eventType),
        outcome = ExecutionAuditOutcome.valueOf(outcome),
        occurredAtEpochMillis = occurredAtEpochMillis,
        reasonCodes = reasonCodes.takeIf { it.isNotEmpty() }?.split("|") ?: emptyList(),
        riskProfileId = riskProfileId,
        riskProfileVersion = riskProfileVersion,
        sourceId = sourceId
    ).also(ExecutionAuditEventValidator::validate)
}
