package com.aportiq.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ExecutionAuditEventValidatorTest {
    private fun event(
        eventId: String = "event-1",
        correlationId: String = "correlation-1",
        portfolioId: String = "portfolio-1",
        brokerAccountId: String? = "paper-account-1",
        proposalId: String? = "proposal-1",
        orderId: String? = null,
        executionId: String? = null,
        eventType: ExecutionAuditEventType = ExecutionAuditEventType.RISK_EVALUATED,
        outcome: ExecutionAuditOutcome = ExecutionAuditOutcome.REJECTED,
        occurredAt: Long = 1_000L,
        sequence: Long = 1L,
        reasonCodes: List<String> = listOf("KILL_SWITCH_ACTIVE"),
        riskProfileId: String? = "balanced-eod",
        riskProfileVersion: Int? = 3,
        sourceId: String? = "aportiq-paper"
    ) = ExecutionAuditEvent(
        eventId = eventId,
        correlationId = correlationId,
        portfolioId = portfolioId,
        brokerAccountId = brokerAccountId,
        proposalId = proposalId,
        orderId = orderId,
        executionId = executionId,
        eventType = eventType,
        outcome = outcome,
        occurredAtEpochMillis = occurredAt,
        sequenceNumber = sequence,
        reasonCodes = reasonCodes,
        riskProfileId = riskProfileId,
        riskProfileVersion = riskProfileVersion,
        sourceId = sourceId
    )

    @Test
    fun acceptsCompleteDecisionEventAndPreservesCorrelationAndPolicyVersion() {
        val value = event()

        ExecutionAuditEventValidator.validate(value)

        assertEquals("correlation-1", value.correlationId)
        assertEquals("balanced-eod", value.riskProfileId)
        assertEquals(3, value.riskProfileVersion)
        assertEquals(listOf("KILL_SWITCH_ACTIVE"), value.reasonCodes)
    }

    @Test
    fun rejectsMissingEventCorrelationOrPortfolioIdentity() {
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(eventId = " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(correlationId = " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(portfolioId = " "))
        }
    }

    @Test
    fun rejectsNegativeTimestampAndNonPositiveSequence() {
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(occurredAt = -1L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(sequence = 0L))
        }
    }

    @Test
    fun rejectsBlankOrUnstableReasonCodes() {
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(reasonCodes = listOf(" ")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(reasonCodes = listOf("Kill switch active")))
        }
    }

    @Test
    fun requiresRiskProfileIdentityAndVersionToBePresentTogether() {
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(riskProfileId = "balanced-eod", riskProfileVersion = null))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(event(riskProfileId = null, riskProfileVersion = 0))
        }
    }

    @Test
    fun rejectsExecutionWithoutOrderCorrelation() {
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionAuditEventValidator.validate(
                event(eventType = ExecutionAuditEventType.FILL_RECORDED, executionId = "fill-1")
            )
        }
    }
}
