package com.aportiq.core.domain

import kotlinx.coroutines.CancellationException

/**
 * Application boundary for mandatory pre-trade evaluation.
 *
 * A missing context is not equivalent to an approval: callers must provide a
 * complete, point-in-time request and may proceed only when the evaluator
 * explicitly returns APPROVED.
 */
data class PreTradeRiskGateResult(
    val allowed: Boolean,
    val decision: PreTradeDecision?,
    val rejectionCode: String?
)

object PreTradeRiskGate {
    const val MISSING_CONTEXT = "PRETRADE_CONTEXT_MISSING"
    const val RISK_REJECTED = "PRETRADE_RISK_REJECTED"
    const val EVALUATION_FAILED = "PRETRADE_EVALUATION_FAILED"

    /**
     * Executes context capture and evaluation as one fail-closed boundary.
     *
     * Snapshot providers may fail because a quote, valuation, classification,
     * or policy is unavailable. Such failures must never be interpreted as an
     * approval. Coroutine cancellation is deliberately propagated unchanged.
     */
    suspend fun evaluateSafely(
        requestProvider: suspend () -> PreTradeEvaluationRequest?
    ): PreTradeRiskGateResult {
        return try {
            evaluate(requestProvider())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            PreTradeRiskGateResult(
                allowed = false,
                decision = null,
                rejectionCode = EVALUATION_FAILED
            )
        }
    }

    fun evaluate(request: PreTradeEvaluationRequest?): PreTradeRiskGateResult {
        if (request == null) {
            return PreTradeRiskGateResult(
                allowed = false,
                decision = null,
                rejectionCode = MISSING_CONTEXT
            )
        }

        val decision = PreTradeRiskEvaluator.evaluate(request)
        return if (decision.status == PreTradeDecisionStatus.APPROVED) {
            PreTradeRiskGateResult(
                allowed = true,
                decision = decision,
                rejectionCode = null
            )
        } else {
            PreTradeRiskGateResult(
                allowed = false,
                decision = decision,
                rejectionCode = RISK_REJECTED
            )
        }
    }
}
