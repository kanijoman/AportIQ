package com.aportiq.core.domain

import java.security.MessageDigest

/**
 * A pre-trade decision as stored (#294). It is bound to the SHA-256 of the exact proposal payload it judged, keeps the
 * profile version and policy it was judged with, and authorizes approval only for a short time
 * ([AportIqRiskPolicy.DECISION_VALIDITY_MILLIS]). A rejection is recorded even when no evaluation was possible.
 */
data class PreTradeDecisionRecord(
    val proposalId: String,
    val proposalPayloadDigest: String,
    val origin: ProposalOrigin,
    val status: PreTradeDecisionStatus,
    val reasons: List<PreTradeRejectionReason>,
    val profileId: String?,
    val profileVersion: Int?,
    val policyVersion: String,
    val evaluatedAtEpochMillis: Long
) {
    init {
        require(proposalId.isNotBlank() && proposalPayloadDigest.isNotBlank() && policyVersion.isNotBlank()) {
            "Decision identity, payload digest and policy version are required"
        }
        require((status == PreTradeDecisionStatus.APPROVED) == reasons.isEmpty()) {
            "An approval has no reasons and a rejection has at least one"
        }
        require(evaluatedAtEpochMillis >= 0L) { "Evaluation time cannot be negative" }
    }

    /** The last instant at which this decision can still authorize an approval. */
    val expiresAtEpochMillis: Long get() = evaluatedAtEpochMillis + AportIqRiskPolicy.DECISION_VALIDITY_MILLIS

    fun isExpired(nowEpochMillis: Long): Boolean = nowEpochMillis > expiresAtEpochMillis

    /** Whether this decision lets [proposalId] with payload [payloadDigest] be approved at [nowEpochMillis]. */
    fun authorizes(proposalId: String, payloadDigest: String, nowEpochMillis: Long): Boolean =
        status == PreTradeDecisionStatus.APPROVED &&
            this.proposalId == proposalId &&
            proposalPayloadDigest == payloadDigest &&
            nowEpochMillis >= evaluatedAtEpochMillis &&
            !isExpired(nowEpochMillis)

    companion object {
        fun of(decision: PreTradeDecision, origin: ProposalOrigin, payloadDigest: String) = PreTradeDecisionRecord(
            proposalId = decision.proposalId,
            proposalPayloadDigest = payloadDigest,
            origin = origin,
            status = decision.status,
            reasons = decision.reasons,
            profileId = decision.riskSnapshot.profile.profileId,
            profileVersion = decision.riskSnapshot.profile.version,
            policyVersion = AportIqRiskPolicy.VERSION,
            evaluatedAtEpochMillis = decision.evaluatedAtEpochMillis
        )

        fun rejectedWithoutEvaluation(
            proposalId: String,
            payloadDigest: String,
            origin: ProposalOrigin,
            reason: PreTradeRejectionReason,
            evaluatedAtEpochMillis: Long
        ) = PreTradeDecisionRecord(
            proposalId = proposalId,
            proposalPayloadDigest = payloadDigest,
            origin = origin,
            status = PreTradeDecisionStatus.REJECTED,
            reasons = listOf(reason),
            profileId = null,
            profileVersion = null,
            policyVersion = AportIqRiskPolicy.VERSION,
            evaluatedAtEpochMillis = evaluatedAtEpochMillis
        )

        /** Lowercase hex SHA-256 of the UTF-8 payload. */
        fun payloadDigest(payload: String): String =
            MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
    }
}
