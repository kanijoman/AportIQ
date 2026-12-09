package com.aportiq.app

import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.ProposalOrigin
import org.junit.Assert.assertEquals
import org.junit.Test

/** #288: a rejection tells the user why, with an action for the causes they can fix themselves. */
class PreTradeDecisionTextTest {
    private fun rejected(vararg reasons: PreTradeRejectionReason) = PreTradeDecisionRecord(
        proposalId = "proposal-1", proposalPayloadDigest = "digest", origin = ProposalOrigin.MANUAL,
        status = PreTradeDecisionStatus.REJECTED, reasons = reasons.toList(), profileId = null, profileVersion = null,
        policyVersion = AportIqRiskPolicy.VERSION, evaluatedAtEpochMillis = 1L
    )

    @Test fun knownCausesAreExplainedAndTheRestKeepTheirDocumentedCode() {
        val text = PreTradeDecisionText.describe(
            rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE, PreTradeRejectionReason.SPREAD_LIMIT_EXCEEDED)
        )
        assertEquals(
            "El control de riesgo rechaza la propuesta: interruptor de emergencia activo; SPREAD_LIMIT_EXCEEDED. " +
                "Los códigos están descritos en RISK.md.",
            text
        )
    }

    @Test fun anApprovalSaysSo() {
        val approved = rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE)
            .copy(status = PreTradeDecisionStatus.APPROVED, reasons = emptyList())
        assertEquals("El control de riesgo aprueba la propuesta.", PreTradeDecisionText.describe(approved))
    }
}
