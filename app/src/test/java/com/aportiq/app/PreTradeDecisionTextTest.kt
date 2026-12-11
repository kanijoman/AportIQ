package com.aportiq.app

import com.aportiq.core.domain.AportIqRiskPolicy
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
