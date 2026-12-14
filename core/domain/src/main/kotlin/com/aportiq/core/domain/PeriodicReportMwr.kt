package com.aportiq.core.domain

import java.math.BigDecimal

/** Why a report has no money-weighted return (#327). */
enum class MwrUnavailableReason {
    /** The caller supplied no exact-dated owner flows; the MWR is never approximated from valuations. */
    NOT_PROVIDED,

    /** The flows do not form a single-root series (nothing invested, all equity lost, several sign changes…). */
    NOT_COMPUTABLE
}

sealed interface MwrOutcome {
    /** Annualized XIRR (days / 365); a short window can annualize to a very large number. */
    data class Available(val annualizedRate: BigDecimal) : MwrOutcome
    data class Unavailable(val reason: MwrUnavailableReason) : MwrOutcome
}

internal object PeriodicReportMwr {
    /**
     * Opening equity counts as invested at the period start; flows at or before the start are
     * already in it. Closing equity is the terminal value.
     */
    fun of(
        openingEquity: BigDecimal,
        closingEquity: BigDecimal,
        startEpochMillis: Long,
        endEpochMillis: Long,
        externalFlows: List<PortfolioCashFlow>?
    ): MwrOutcome {
        if (externalFlows == null) return MwrOutcome.Unavailable(MwrUnavailableReason.NOT_PROVIDED)
        val inPeriod = externalFlows.filter { it.occurredAtEpochMillis > startEpochMillis }
        val opening = if (openingEquity.signum() > 0) {
            listOf(PortfolioCashFlow(openingEquity, startEpochMillis, ExternalCashFlowType.DEPOSIT))
        } else emptyList()
        val flows = opening + inPeriod
        return try {
            MwrOutcome.Available(PortfolioReturnsCalculator.calculateMwr(flows, closingEquity, endEpochMillis))
        } catch (_: IllegalArgumentException) {
            MwrOutcome.Unavailable(MwrUnavailableReason.NOT_COMPUTABLE)
        }
    }
}
