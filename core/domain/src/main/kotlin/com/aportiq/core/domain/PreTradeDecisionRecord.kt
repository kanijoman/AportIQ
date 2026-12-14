package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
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
    val evaluatedAtEpochMillis: Long,
    /** The quote and costs the decision rested on (#246); null when no evaluation took place or it predates #246. */
    val basis: DecisionBasis? = null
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

    /**
     * Whether the market an order would meet is still the one this decision judged: null when it is, else why not.
     * Fails closed: a decision without basis (or no current market) never lets an order through.
     */
    fun marketDenial(market: ApprovalMarket?): MarketDenial? {
        val judged = basis ?: return MarketDenial.NO_BASIS
        return when {
            market == null -> MarketDenial.NO_CURRENT_MARKET
            !sameCosts(judged.costs, market.costs) -> MarketDenial.COSTS_CHANGED
            deviationBps(judged.midPrice, market.midPrice) > judged.maxPriceDeviationBps -> MarketDenial.PRICE_MOVED
            else -> null
        }
    }

    private fun deviationBps(judged: BigDecimal, current: BigDecimal): BigDecimal =
        current.subtract(judged).abs().multiply(BASIS_POINTS).divide(judged, MathContext.DECIMAL128)

    private fun sameCosts(a: PaperExecutionPolicy, b: PaperExecutionPolicy) =
        a.maxQuoteAgeMillis == b.maxQuoteAgeMillis &&
            a.slippageBps.compareTo(b.slippageBps) == 0 &&
            a.fixedFee.compareTo(b.fixedFee) == 0 &&
            a.proportionalFeeRate.compareTo(b.proportionalFeeRate) == 0

    companion object {
        private val BASIS_POINTS = BigDecimal("10000")

        fun of(
            decision: PreTradeDecision,
            origin: ProposalOrigin,
            payloadDigest: String,
            basis: DecisionBasis? = null
        ) = PreTradeDecisionRecord(
            proposalId = decision.proposalId,
            proposalPayloadDigest = payloadDigest,
            origin = origin,
            status = decision.status,
            reasons = decision.reasons,
            profileId = decision.riskSnapshot.profile.profileId,
            profileVersion = decision.riskSnapshot.profile.version,
            policyVersion = AportIqRiskPolicy.VERSION,
            evaluatedAtEpochMillis = decision.evaluatedAtEpochMillis,
            basis = basis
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
