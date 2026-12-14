package com.aportiq.app

import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.PaperOrderProposalEntity
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PaperOrderEstimate
import com.aportiq.core.domain.PaperOrderEstimator
import com.aportiq.core.domain.PaperOrderExposureEstimator
import com.aportiq.core.domain.PaperOrderExposureImpact
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.PortfolioPerformanceSnapshot
import com.aportiq.core.domain.PortfolioPerformanceCalculator
import java.math.BigDecimal

/** Valuation of a portfolio at an instant (ledger, cached prices and FX), or null when it cannot be established. */
fun interface PortfolioValuationSource {
    suspend fun valuationOrNull(
        portfolioId: String,
        baseCurrency: String,
        fx: List<FxObservation>,
        atEpochMillis: Long
    ): PortfolioPerformanceSnapshot?
}

/** What the proposal queue shows for each pending proposal, by proposal id. */
data class PaperProposalPreviews(
    val estimates: Map<String, PaperOrderEstimate>,
    val impacts: Map<String, PaperOrderExposureImpact>
)

/**
 * Expected cost of the pending paper proposals (#300), for display only: it reads the cached quote of each proposal's
 * listing and the FX rate a valuation would use, and leaves the arithmetic to [PaperOrderEstimator]. A proposal without
 * a usable quote has no estimate; one without an FX rate keeps its quote-currency amounts.
 */
class PaperProposalEstimates(
    private val fxObservations: FxObservationRepository,
    private val policy: PaperExecutionPolicy,
    private val quoteFor: (instrumentId: String, listingId: String) -> PaperMarketQuote?,
    private val valuationFor: PortfolioValuationSource,
    private val nowEpochMillis: () -> Long
) {
    /**
     * Estimates and exposure impacts of the pending [proposals]. Clock and FX are read once, so the estimate, the sale
     * valuation and the portfolio valuation share one snapshot; call it again whenever the ledger or the prices change.
     * A proposal without estimate, base value, valuation or priced sale has no impact.
     */
    suspend fun previews(baseCurrency: String, proposals: List<PaperOrderProposalEntity>): PaperProposalPreviews {
        val pending = proposals.filter { it.status == PENDING }
        if (pending.isEmpty()) return PaperProposalPreviews(emptyMap(), emptyMap())
        val now = nowEpochMillis()
        val fx = fxObservations.observationsReceivedBy(now)
        val valuations = HashMap<String, PortfolioPerformanceSnapshot?>()
        val estimates = HashMap<String, PaperOrderEstimate>()
        val impacts = HashMap<String, PaperOrderExposureImpact>()
        for (proposal in pending) {
            val request = decodeOrNull(proposal) ?: continue
            val quote = quoteFor(proposal.instrumentId, proposal.listingId)
            val fxRate = rate(request.currency, baseCurrency, now, fx)
            val estimate = PaperOrderEstimator.estimate(request, quote, policy, baseCurrency, fxRate)
            if (estimate != null) estimates[proposal.id] = estimate
            val valuation = estimate?.let {
                valuations.getOrPut(proposal.portfolioId) {
                    valuationFor.valuationOrNull(proposal.portfolioId, baseCurrency, fx, now)
                }
            }
            if (estimate != null && valuation != null) {
                PaperOrderExposureEstimator.estimate(
                    request, proposal.listingId, estimate.notionalBase, estimate.fxRateToBase, valuation
                )?.let { impacts[proposal.id] = it }
            }
        }
        return PaperProposalPreviews(estimates, impacts)
    }

    private fun decodeOrNull(proposal: PaperOrderProposalEntity) = try {
        PaperBrokerStateCodec.decodeRequestPayload(proposal.requestPayload)
    } catch (_: IllegalArgumentException) {
        null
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
