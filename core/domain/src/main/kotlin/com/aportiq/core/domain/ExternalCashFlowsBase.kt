package com.aportiq.core.domain

/**
 * Owner deposits and withdrawals as exact-dated base-currency flows for the MWR (#327).
 *
 * Uses the same effective-event rule and the same transaction FX selection as
 * [PortfolioPerformanceCalculator] (so the flows add up to its `externalFlowsBase`): events after
 * the valuation instant and reversed pairs are left out, each flow is converted at its own event
 * time, and a missing rate fails with [LedgerException] rather than approximating.
 */
object ExternalCashFlowsBase {
    fun of(
        events: List<LedgerEvent>,
        baseCurrency: String,
        valuationAtEpochMillis: Long,
        maxDataAgeMillis: Long,
        fxObservations: List<FxObservation>,
        fxSelectionPolicy: FxRateSelectionPolicy = FxRateSelectionPolicy.DEFAULT
    ): List<PortfolioCashFlow> {
        val asOf = events.filter { it.occurredAtEpochMillis <= valuationAtEpochMillis }
        val reversedIds = asOf.filter { it.reversesEventId != null }
            .flatMap { listOf(it.id, requireNotNull(it.reversesEventId)) }
            .toSet()
        return asOf
            .filterNot { it.id.isNotBlank() && it.id in reversedIds }
            .filter { it.type == LedgerType.DEPOSIT || it.type == LedgerType.WITHDRAWAL }
            .sortedBy { it.occurredAtEpochMillis }
            .map { event ->
                val amount = event.cashAmount.abs()
                val inBase = if (event.currency == baseCurrency || amount.signum() == 0) amount else {
                    PortfolioPerformanceCalculator.convertCurrency(
                        amount, event.currency, baseCurrency, event.occurredAtEpochMillis, maxDataAgeMillis,
                        fxObservations, fxSelectionPolicy, FxConversionPurpose.TRANSACTION,
                        knownAtEpochMillis = event.occurredAtEpochMillis,
                        fallbackKnownAtEpochMillis = valuationAtEpochMillis
                    ).value
                }
                PortfolioCashFlow(
                    inBase,
                    event.occurredAtEpochMillis,
                    if (event.type == LedgerType.DEPOSIT) {
                        ExternalCashFlowType.DEPOSIT
                    } else {
                        ExternalCashFlowType.WITHDRAWAL
                    }
                )
            }
            .filter { it.amount.signum() > 0 }
    }
}
