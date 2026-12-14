package com.aportiq.app

import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.DecisionBasis
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.ProposalOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #288: a rejection tells the user why, with an action for the causes they can fix themselves. */
class PreTradeDecisionTextTest {
    private fun rejected(vararg reasons: PreTradeRejectionReason) = PreTradeDecisionRecord(
        proposalId = "proposal-1", proposalPayloadDigest = "digest", origin = ProposalOrigin.MANUAL,
        status = PreTradeDecisionStatus.REJECTED, reasons = reasons.toList(), profileId = null, profileVersion = null,
        policyVersion = AportIqRiskPolicy.VERSION, evaluatedAtEpochMillis = 1L
    )

    @Test fun causesAreExplainedInSpanishWithTheirDocumentedCode() {
        val text = PreTradeDecisionText.describe(
            rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE, PreTradeRejectionReason.INSUFFICIENT_CASH)
        )
        assertEquals(
            "El control de riesgo rechaza la propuesta: interruptor de emergencia activo (KILL_SWITCH_ACTIVE); " +
                "efectivo insuficiente en la cuenta paper para la orden y sus costes (INSUFFICIENT_CASH). " +
                "Los códigos están descritos en RISK.md.",
            text
        )
    }

    private fun approved(evaluatedAt: Long) = rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE).copy(
        status = PreTradeDecisionStatus.APPROVED, reasons = emptyList(), evaluatedAtEpochMillis = evaluatedAt
    )

    private val utc = java.time.ZoneOffset.UTC
    private val evaluatedAt = 1_796_702_400_000L // 2026-12-08 04:00 UTC
    private val validity = AportIqRiskPolicy.DECISION_VALIDITY_MILLIS

    @Test fun withoutADecisionTheQueueSaysControlsRunOnApproval() {
        assertEquals(
            "Controles de riesgo: aún no evaluados; se evalúan al aprobar.",
            PreTradeDecisionText.queueStatus(null, evaluatedAt, utc)
        )
    }

    @Test fun aLiveApprovalShowsWhenItExpires() {
        assertEquals(
            "Controles de riesgo: aprobada · evaluada 08/12/2026 04:00 · válida hasta 04:05.",
            PreTradeDecisionText.queueStatus(approved(evaluatedAt), evaluatedAt + 1_000L, utc)
        )
    }

    @Test fun anExpiredApprovalSaysItMustBeEvaluatedAgain() {
        assertEquals(
            "Controles de riesgo: aprobada · evaluada 08/12/2026 04:00 · caducada a las 04:05; " +
                "se evaluará de nuevo al aprobar.",
            PreTradeDecisionText.queueStatus(approved(evaluatedAt), evaluatedAt + validity + 1, utc)
        )
    }

    @Test fun aRejectionListsItsReasonsInSpanish() {
        val text = PreTradeDecisionText.queueStatus(
            rejected(PreTradeRejectionReason.INSUFFICIENT_CASH).copy(evaluatedAtEpochMillis = evaluatedAt),
            evaluatedAt, utc
        )
        assertEquals(
            "Controles de riesgo: rechazada · evaluada 08/12/2026 04:00 · efectivo insuficiente en la cuenta paper " +
                "para la orden y sus costes (INSUFFICIENT_CASH).",
            text
        )
    }

    /** #246: the approval is tied to the quote it was judged with, so the queue shows it. */
    @Test fun aDecisionWithABasisShowsTheQuoteTheGuardAndTheSourceItRestedOn() {
        val basis = DecisionBasis(
            bidPrice = java.math.BigDecimal("99.95"), askPrice = java.math.BigDecimal("100.05"),
            quoteObservedAtEpochMillis = evaluatedAt - 120_000L, quoteSourceId = "EODHD",
            maxPriceDeviationBps = java.math.BigDecimal("25"),
            costs = PaperExecutionPolicy(
                60_000L, java.math.BigDecimal("10"), java.math.BigDecimal.ZERO, java.math.BigDecimal("0.001")
            )
        )
        assertEquals(
            "Cotización evaluada: bid 99,95 · ask 100,05 (EODHD, 08/12/2026 03:58) · la aprobación caduca si el " +
                "precio medio se mueve más de 25 pb o cambian los costes de simulación.",
            PreTradeDecisionText.basisLine(approved(evaluatedAt).copy(basis = basis), utc)
        )
        assertEquals(null, PreTradeDecisionText.basisLine(approved(evaluatedAt), utc))
    }

    /** CodeRabbit #331: a rejection keeps its basis (kill switch, limits) but must not talk about an approval. */
    @Test fun aRejectedDecisionShowsTheQuoteWithoutTalkingAboutAnApprovalRegression() {
        val basis = DecisionBasis(
            bidPrice = java.math.BigDecimal("99.95"), askPrice = java.math.BigDecimal("100.05"),
            quoteObservedAtEpochMillis = evaluatedAt - 120_000L, quoteSourceId = "EODHD",
            maxPriceDeviationBps = java.math.BigDecimal("25"),
            costs = PaperExecutionPolicy(
                60_000L, java.math.BigDecimal("10"), java.math.BigDecimal.ZERO, java.math.BigDecimal("0.001")
            )
        )
        val rejected = rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE).copy(
            evaluatedAtEpochMillis = evaluatedAt, basis = basis
        )
        assertEquals(
            "Cotización evaluada: bid 99,95 · ask 100,05 (EODHD, 08/12/2026 03:58).",
            PreTradeDecisionText.basisLine(rejected, utc)
        )
    }

    /** Regression (CodeRabbit on #295): rejections such as DUPLICATE_ORDER showed only the enum code. */
    @Test fun everyReasonHasItsOwnSpanishTextRegression() {
        val texts = PreTradeRejectionReason.entries.associateWith { PreTradeDecisionText.reason(it) }
        texts.forEach { (reason, text) ->
            assertTrue("$reason has no Spanish text", text.isNotBlank() && !text.contains(reason.name))
        }
        assertEquals("two reasons share a text", texts.size, texts.values.toSet().size)
    }

    @Test fun anApprovalSaysSo() {
        val approved = rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE)
            .copy(status = PreTradeDecisionStatus.APPROVED, reasons = emptyList())
        assertEquals("El control de riesgo aprueba la propuesta.", PreTradeDecisionText.describe(approved))
    }
}
