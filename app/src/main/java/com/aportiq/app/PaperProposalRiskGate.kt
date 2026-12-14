package com.aportiq.app

import com.aportiq.core.data.KillSwitchRepository
import com.aportiq.core.data.PaperOrderProposalEntity
import com.aportiq.core.data.PreTradeDecisionRepository
import com.aportiq.core.data.RiskProfileRepository
import com.aportiq.core.domain.DecisionBasis
import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeEvaluationRequest
import com.aportiq.core.domain.PreTradeInputsUnavailable
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.PreTradeRiskEvaluator
import com.aportiq.core.domain.PreTradeStateBuilder
import com.aportiq.core.domain.ProposalOrigin
import com.aportiq.core.domain.RiskProfileSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The pre-trade gate of a paper proposal (#288): resolves the active risk profile, reads the inputs, evaluates and
 * records the decision bound to the exact payload. Every outcome is recorded, including the ones where no evaluation
 * was possible; only a recorded approval lets [com.aportiq.core.data.PaperTradingRepository.approveProposal] proceed.
 * Proposals created in the app are MANUAL: they carry no signal and face every limit.
 */
class PaperProposalRiskGate(
    private val reader: PreTradeInputsReader,
    private val riskProfiles: RiskProfileRepository,
    private val killSwitch: KillSwitchRepository,
    private val decisions: PreTradeDecisionRepository,
    private val now: () -> Long = System::currentTimeMillis
) {
    /** One evaluation and its follow-up at a time: see [evaluateThen]. */
    private val approvals = Mutex()

    /**
     * Evaluates and, only when approved, runs [onApproved] (the human approval and the submission) before any other
     * evaluation starts. Two approvals therefore never read the same exposure: the second one sees the first order.
     */
    suspend fun evaluateThen(
        proposal: PaperOrderProposalEntity,
        quote: PaperMarketQuote?,
        onApproved: suspend () -> Unit
    ): PreTradeDecisionRecord = approvals.withLock {
        val decision = evaluate(proposal, quote)
        if (decision.status == PreTradeDecisionStatus.APPROVED) onApproved()
        decision
    }

    suspend fun evaluate(proposal: PaperOrderProposalEntity, quote: PaperMarketQuote?): PreTradeDecisionRecord {
        val at = now()
        val digest = PreTradeDecisionRecord.payloadDigest(proposal.requestPayload)
        val record = try {
            evaluated(proposal, quote, digest, at)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unavailable: PreTradeInputsUnavailable) {
            PreTradeDecisionRecord.rejectedWithoutEvaluation(
                proposal.id, digest, ProposalOrigin.MANUAL, unavailable.reason, at
            )
        }
        decisions.record(record)
        return record
    }

    private suspend fun evaluated(
        proposal: PaperOrderProposalEntity,
        quote: PaperMarketQuote?,
        digest: String,
        at: Long
    ): PreTradeDecisionRecord {
        val snapshot = activeSnapshot(proposal.portfolioId, at)
        val usableQuote = quote ?: throw PreTradeInputsUnavailable(
            PreTradeRejectionReason.INVALID_MARKET_DATA, "No paper quote for the proposal listing"
        )
        val request = decodedRequest(proposal)
        val reading = reader.read(
            proposal, request, usableQuote, killSwitch.isActive(), snapshot.profile.orderWindowMillis, at
        )
        val built = PreTradeStateBuilder.build(reading.stateInputs)
        val decision = PreTradeRiskEvaluator.evaluate(
            PreTradeEvaluationRequest(
                origin = ProposalOrigin.MANUAL,
                signal = null,
                riskSnapshot = snapshot,
                proposal = built.proposal,
                portfolioState = built.state,
                evaluatedAtEpochMillis = at,
                marketQuality = built.marketQuality,
                instrumentClassification = reading.classification
            )
        )
        val inputs = reading.stateInputs
        val basis = DecisionBasis(
            bidPrice = inputs.quote.bid, askPrice = inputs.quote.ask,
            quoteObservedAtEpochMillis = inputs.quote.observedAtEpochMillis, quoteSourceId = inputs.quote.sourceId,
            maxPriceDeviationBps = snapshot.profile.maxPriceDeviationBps, costs = inputs.costs
        )
        return PreTradeDecisionRecord.of(decision, ProposalOrigin.MANUAL, digest, basis)
    }

    private fun decodedRequest(proposal: PaperOrderProposalEntity) = try {
        PaperBrokerStateCodec.decodeRequestPayload(proposal.requestPayload)
    } catch (invalid: IllegalArgumentException) {
        throw PreTradeInputsUnavailable(PreTradeRejectionReason.INVALID_PROPOSAL, invalid.message.orEmpty(), invalid)
    }

    /** No single active portfolio profile is a rejection, never a default profile. */
    private suspend fun activeSnapshot(portfolioId: String, at: Long): RiskProfileSnapshot = try {
        riskProfiles.snapshotFor(portfolioId, strategyId = null, evaluatedAtEpochMillis = at)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (missing: IllegalArgumentException) {
        throw PreTradeInputsUnavailable(
            PreTradeRejectionReason.RISK_PROFILE_MISSING, missing.message.orEmpty(), missing
        )
    }
}
