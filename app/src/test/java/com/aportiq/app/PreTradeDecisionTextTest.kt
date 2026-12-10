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
