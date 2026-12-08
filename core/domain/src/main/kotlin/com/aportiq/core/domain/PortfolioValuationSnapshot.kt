package com.aportiq.core.domain

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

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

data class CompletePortfolioValuationSnapshot(
    val metadata: PortfolioValuationSnapshot,
    val performance: PortfolioPerformanceSnapshot
) {
    init {
        require(metadata.baseCurrency == performance.baseCurrency)
        require(metadata.valuationAtEpochMillis == performance.valuationAtEpochMillis)
        require(metadata.fxSelectionPolicyVersion == performance.fxSelectionPolicyVersion)
        require(metadata.totalEquityBase.compareTo(performance.totalEquityBase) == 0)
        require(metadata.marketValueBase.compareTo(performance.marketValueBase) == 0)
        require(metadata.cashValueBase.compareTo(performance.cashValueBase) == 0)
        require(metadata.externalFlowsBase.compareTo(performance.externalFlowsBase) == 0)
        require(performance.totalEquityBase.compareTo(
            performance.marketValueBase.add(performance.cashValueBase)
        ) == 0) { "Performance snapshot equity does not reconcile" }
        require(performance.marketDataUsed.all { it.basis == MarketPriceBasis.RAW }) {
            "Only RAW market observations may be persisted in a risk valuation snapshot"
        }
    }
}

object PortfolioValuationSnapshotValidator {
    private val currencyPattern = Regex("[A-Z]{3}")
    private val digestPattern = Regex("[a-f0-9]{64}")

    fun validate(snapshot: PortfolioValuationSnapshot) {
        require(snapshot.portfolioId.isNotBlank()) { "Portfolio id is required" }
        require(snapshot.valuationAtEpochMillis >= 0L) { "Valuation timestamp must be non-negative" }
        require(snapshot.capturedAtEpochMillis >= snapshot.valuationAtEpochMillis) {
            "Capture cannot precede valuation"
        }
        require(snapshot.valuationDateUtc.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) {
            "Valuation date must use ISO-8601 UTC date format"
        }
        val date = try {
            LocalDate.parse(snapshot.valuationDateUtc)
        } catch (exception: DateTimeParseException) {
            throw IllegalArgumentException("Invalid UTC valuation date", exception)
        }
        val valuationDate = Instant.ofEpochMilli(snapshot.valuationAtEpochMillis)
            .atZone(ZoneOffset.UTC)
            .toLocalDate()
        require(date == valuationDate) { "Valuation date must match valuation timestamp in UTC" }
        require(snapshot.baseCurrency.matches(currencyPattern)) {
            "Base currency must be an uppercase ISO-style three-letter code"
        }
        require(snapshot.totalEquityBase > BigDecimal.ZERO) { "Total equity must be positive" }
        require(snapshot.marketValueBase >= BigDecimal.ZERO) { "Market value cannot be negative" }
        require(snapshot.totalEquityBase.compareTo(
            snapshot.marketValueBase.add(snapshot.cashValueBase)
        ) == 0) { "Equity must reconcile with market value and cash" }
        require(snapshot.fxSelectionPolicyVersion.isNotBlank()) {
            "FX selection policy version is required"
        }
        require(snapshot.provenanceDigest.matches(digestPattern)) {
            "Provenance digest must be a lowercase SHA-256 hex string"
        }
        require(snapshot.maxDataAgeMillis > 0L) { "Maximum data age must be positive" }
    }
}
