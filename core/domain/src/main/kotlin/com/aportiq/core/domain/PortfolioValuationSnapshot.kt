package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Immutable record of a complete portfolio valuation captured on its UTC reporting date.
 * The provenance digest fingerprints the exact ledger/market/FX inputs used.
 */
data class PortfolioValuationSnapshot(
    val portfolioId: String,
    val valuationDateUtc: String,
    val valuationAtEpochMillis: Long,
    val capturedAtEpochMillis: Long,
    val baseCurrency: String,
    val totalEquityBase: BigDecimal,
    val marketValueBase: BigDecimal,
    val cashValueBase: BigDecimal,
    val externalFlowsBase: BigDecimal,
    val fxSelectionPolicyVersion: String,
    val provenanceDigest: String,
    val maxDataAgeMillis: Long
)

object PortfolioValuationSnapshotValidator {
    fun validate(snapshot: PortfolioValuationSnapshot) {
        throw UnsupportedOperationException("Portfolio valuation snapshot validation is not implemented")
    }
}
