package com.aportiq.core.domain

/**
 * The one rule for picking the price that values a holding: only RAW prices (ledger quantities are actual
 * units), observed and received by [knownAt]; the newest session wins and, within it, the latest revision
 * received. Callers filter the instrument, listing, currency and freshness they need.
 */
object MarketPriceSelection {
    private val newestRevision =
        compareBy<MarketPriceObservation> { it.observedAtEpochMillis }.thenBy { it.receivedAtEpochMillis }

    fun latestRaw(candidates: Sequence<MarketPriceObservation>, knownAt: Long): MarketPriceObservation? =
        candidates.filter {
            it.basis == MarketPriceBasis.RAW &&
                it.observedAtEpochMillis <= knownAt &&
                it.receivedAtEpochMillis <= knownAt
        }.maxWithOrNull(newestRevision)
}
