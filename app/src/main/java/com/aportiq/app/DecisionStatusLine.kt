package com.aportiq.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.aportiq.core.domain.PaperOrderEstimate
import com.aportiq.core.domain.PaperOrderExposureImpact
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import java.time.ZoneId

/** Outcome and expiry of the pre-trade controls; the clock only refreshes what is shown (the domain decides). */
@Composable
fun DecisionStatusLine(decision: PreTradeDecisionRecord?) {
    val now by rememberNowMillis()
    val text = PreTradeDecisionText.queueStatus(decision, now, ZoneId.systemDefault())
    val approved = decision?.status == PreTradeDecisionStatus.APPROVED && !decision.isExpired(now)
    if (decision == null || approved) {
        Text(text, style = MaterialTheme.typography.bodySmall)
    } else {
        StaleDataNotice(text)
    }
    if (decision != null) {
        PreTradeDecisionText.basisLine(decision, ZoneId.systemDefault())?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Expected cost of a pending proposal; without a quote or limit price the user is told how to get one. */
@Composable
fun EstimateLines(estimate: PaperOrderEstimate?, impact: PaperOrderExposureImpact? = null) {
    if (estimate == null) {
        Text(
            "Costes estimados: consulta el bid/ask de este listing para calcularlos.",
            style = MaterialTheme.typography.bodySmall
        )
        return
    }
    PaperEstimateText.lines(estimate).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (impact != null) {
        PaperEstimateText.exposureLines(impact).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
