package com.aportiq.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** #294: a stored decision is bound to the exact proposal payload and only authorizes approval for a short time. */
class PreTradeDecisionRecordTest : PreTradeEvaluatorFixture() {
    private val digest = PreTradeDecisionRecord.payloadDigest("request-v1")
    private val validity = AportIqRiskPolicy.DECISION_VALIDITY_MILLIS

    private fun approved() = PreTradeDecisionRecord.of(
        PreTradeDecision("proposal-1", PreTradeDecisionStatus.APPROVED, emptyList(), riskSnapshot, now),
        ProposalOrigin.MANUAL,
        digest
    )

    @Test fun theDigestIdentifiesThePayloadExactly() {
        assertEquals(64, digest.length)
        assertEquals(digest, PreTradeDecisionRecord.payloadDigest("request-v1"))
        assertNotEquals(digest, PreTradeDecisionRecord.payloadDigest("request-v1 "))
    }

    @Test fun anEvaluatedDecisionKeepsTheProfileAndPolicyItWasJudgedWith() {
        val record = approved()
        assertEquals(profile.profileId, record.profileId)
        assertEquals(profile.version, record.profileVersion)
        assertEquals(AportIqRiskPolicy.VERSION, record.policyVersion)
        assertEquals(ProposalOrigin.MANUAL, record.origin)
    }

    @Test fun expiresExactlyWhenItStopsAuthorizing() {
        val record = approved()
        assertEquals(now + validity, record.expiresAtEpochMillis)
        assertFalse(record.isExpired(now + validity))
        assertTrue(record.isExpired(now + validity + 1))
    }

    @Test fun onlyARecentApprovalOfTheSamePayloadAuthorizes() {
        val record = approved()
        assertTrue(record.authorizes("proposal-1", digest, now))
        assertTrue(record.authorizes("proposal-1", digest, now + validity))
        assertFalse(record.authorizes("proposal-1", digest, now + validity + 1))
        assertFalse(record.authorizes("proposal-1", digest, now - 1))
        assertFalse(record.authorizes("proposal-2", digest, now))
        assertFalse(record.authorizes("proposal-1", PreTradeDecisionRecord.payloadDigest("request-v2"), now))
    }

    @Test fun aRejectionNeverAuthorizesEvenWithoutAnEvaluation() {
        val rejected = PreTradeDecisionRecord.rejectedWithoutEvaluation(
            "proposal-1", digest, ProposalOrigin.MANUAL, PreTradeRejectionReason.RISK_PROFILE_MISSING, now
        )
        assertEquals(listOf(PreTradeRejectionReason.RISK_PROFILE_MISSING), rejected.reasons)
        assertNull(rejected.profileId)
        assertFalse(rejected.authorizes("proposal-1", digest, now))
    }

    @Test fun statusAndReasonsMustAgree() {
        assertThrows(IllegalArgumentException::class.java) {
            approved().copy(reasons = listOf(PreTradeRejectionReason.KILL_SWITCH_ACTIVE))
        }
        assertThrows(IllegalArgumentException::class.java) {
            approved().copy(status = PreTradeDecisionStatus.REJECTED)
        }
    }
}
