package com.aportiq.app

import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.PaperOrderProposalEntity
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PaperOrderEstimate
import com.aportiq.core.domain.PaperOrderEstimator
import com.aportiq.core.domain.PortfolioPerformanceCalculator
import java.math.BigDecimal

/**
 * Expected cost of the pending paper proposals (#300), for display only: it reads the cached quote of each proposal's
 * listing and the FX rate a valuation would use, and leaves the arithmetic to [PaperOrderEstimator]. A proposal without
 * a usable quote has no estimate; one without an FX rate keeps its quote-currency amounts.
 */
class PaperProposalEstimates(
    private val fxObservations: FxObservationRepository,
    private val policy: PaperExecutionPolicy,
    private val quoteFor: (instrumentId: String, listingId: String) -> PaperMarketQuote?,
    private val nowEpochMillis: () -> Long
) {
    suspend fun forPending(
        baseCurrency: String,
        proposals: List<PaperOrderProposalEntity>
    ): Map<String, PaperOrderEstimate> {
        val pending = proposals.filter { it.status == PENDING }
        if (pending.isEmpty()) return emptyMap()
        val now = nowEpochMillis()
        val fx = fxObservations.observationsReceivedBy(now)
        return pending.mapNotNull { proposal ->
            val request = try {
                PaperBrokerStateCodec.decodeRequestPayload(proposal.requestPayload)
            } catch (_: IllegalArgumentException) {
                return@mapNotNull null
            }
            val quote = quoteFor(proposal.instrumentId, proposal.listingId)
            val fxRate = rate(request.currency, baseCurrency, now, fx)
            PaperOrderEstimator.estimate(request, quote, policy, baseCurrency, fxRate)?.let { proposal.id to it }
        }.toMap()
    }

    private fun rate(
        from: String,
        to: String,
        now: Long,
        fx: List<com.aportiq.core.domain.FxObservation>
    ): BigDecimal? = try {
        PortfolioPerformanceCalculator.valuationRate(
            from, to, now, PortfolioRiskSnapshotCapture.MAX_DATA_AGE_MILLIS, fx
        )
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val PENDING = "PENDING"
    }
}
