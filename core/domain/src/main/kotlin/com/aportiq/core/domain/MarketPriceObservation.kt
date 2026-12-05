package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * A point-in-time market price observation.
 *
 * observedAt describes when the market value was valid; receivedAt records
 * when this application learned it. Keeping both timestamps prevents
 * historical valuations from seeing late-arriving data.
 */
data class MarketPriceObservation(
    val instrumentId: String,
    val currency: String,
    val price: BigDecimal,
    val observedAtEpochMillis: Long,
    val source: String,
    val basis: MarketPriceBasis,
    val receivedAtEpochMillis: Long
)

/** Price adjustment semantics supplied by the market-data provider. */
enum class MarketPriceBasis {
    RAW,
    SPLIT_ADJUSTED,
    TOTAL_RETURN_ADJUSTED
}
