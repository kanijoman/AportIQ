package com.aportiq.core.domain

/**
 * Append-only audit vocabulary for the complete decision-to-reconciliation
 * lifecycle. Events deliberately contain identifiers and reason codes rather
 * than arbitrary request/response payloads, which may contain credentials or
 * personal data.
 */
enum class ExecutionAuditEventType {
    SIGNAL_CREATED,
    RISK_EVALUATED,
    PROPOSAL_CREATED,
    PROPOSAL_APPROVED,
    PROPOSAL_REJECTED,
    ORDER_SUBMITTED,
    ORDER_ACCEPTED,
    ORDER_REJECTED,
    ORDER_CANCELLED,
    FILL_RECORDED,
    EXTERNAL_CALL_SUCCEEDED,
    EXTERNAL_CALL_FAILED,
    RECONCILIATION_COMPLETED,
    RECONCILIATION_FAILED,
    KILL_SWITCH_ACTIVATED,
    KILL_SWITCH_DEACTIVATED
}

enum class ExecutionAuditOutcome {
    INFO,
    SUCCEEDED,
    REJECTED,
    FAILED
}

/**
 * A single immutable fact in a portfolio's execution history.
 *
 * sequenceNumber is monotonic within a portfolio. correlationId links all
 * events produced by one proposal/operation; optional broker identifiers link
 * the durable event to the exact order and fill. Policy identity is retained
 * on risk decisions so later profile edits cannot rewrite the decision context.
 */
data class ExecutionAuditEvent(
    val eventId: String,
    val correlationId: String,
    val portfolioId: String,
    val brokerAccountId: String?,
    val proposalId: String?,
    val orderId: String?,
    val executionId: String?,
    val eventType: ExecutionAuditEventType,
    val outcome: ExecutionAuditOutcome,
    val occurredAtEpochMillis: Long,
    val sequenceNumber: Long,
    val reasonCodes: List<String> = emptyList(),
    val riskProfileId: String? = null,
    val riskProfileVersion: Int? = null,
    val sourceId: String? = null
)

object ExecutionAuditEventValidator {
    private val reasonCodePattern = Regex("[A-Z][A-Z0-9_]{0,63}")

    fun validate(event: ExecutionAuditEvent) {
        require(event.eventId.isNotBlank()) { "Audit event ID is required" }
        require(event.correlationId.isNotBlank()) { "Audit correlation ID is required" }
        require(event.portfolioId.isNotBlank()) { "Audit portfolio ID is required" }
        require(event.brokerAccountId == null || event.brokerAccountId.isNotBlank()) {
            "Audit broker account ID cannot be blank"
        }
        require(event.proposalId == null || event.proposalId.isNotBlank()) {
            "Audit proposal ID cannot be blank"
        }
        require(event.orderId == null || event.orderId.isNotBlank()) {
            "Audit order ID cannot be blank"
        }
        require(event.executionId == null || event.executionId.isNotBlank()) {
            "Audit execution ID cannot be blank"
        }
        require(event.executionId == null || event.orderId != null) {
            "An execution audit event must reference its order"
        }
        if (event.eventType == ExecutionAuditEventType.FILL_RECORDED) {
            require(event.orderId != null && event.executionId != null) {
                "A fill audit event must reference both order and execution"
            }
        }
        require(event.occurredAtEpochMillis >= 0L) { "Audit timestamp cannot be negative" }
        require(event.sequenceNumber > 0L) { "Audit sequence number must be positive" }
        require(event.reasonCodes.distinct().size == event.reasonCodes.size) {
            "Audit reason codes must be unique"
        }
        require(event.reasonCodes.all(reasonCodePattern::matches)) {
            "Audit reason codes must use stable uppercase identifiers"
        }
        require((event.riskProfileId == null) == (event.riskProfileVersion == null)) {
            "Risk profile ID and version must be recorded together"
        }
        event.riskProfileId?.let {
            require(it.isNotBlank()) { "Risk profile ID cannot be blank" }
            require(event.riskProfileVersion!! > 0) { "Risk profile version must be positive" }
        }
        event.sourceId?.let {
            require(it.isNotBlank() && it.none(Char::isISOControl)) {
                "Audit source ID must be non-blank and contain no control characters"
            }
        }
    }
}
