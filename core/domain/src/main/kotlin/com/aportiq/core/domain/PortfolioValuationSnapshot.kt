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


object CompletePortfolioValuationSnapshotValidator {
    fun validate(value: CompletePortfolioValuationSnapshot) {
        val metadata = value.metadata
        val performance = value.performance
        PortfolioValuationSnapshotValidator.validate(metadata)
        require(performance.baseCurrency == metadata.baseCurrency)
        require(performance.valuationAtEpochMillis == metadata.valuationAtEpochMillis)
        require(performance.fxSelectionPolicyVersion == metadata.fxSelectionPolicyVersion)
        require(performance.totalEquityBase.compareTo(metadata.totalEquityBase) == 0)
        require(performance.marketValueBase.compareTo(metadata.marketValueBase) == 0)
        require(performance.cashValueBase.compareTo(metadata.cashValueBase) == 0)
        require(performance.externalFlowsBase.compareTo(metadata.externalFlowsBase) == 0)

        val positionTotal = performance.positionExposuresBase.fold(BigDecimal.ZERO) { total, row ->
            require(row.instrumentId.isNotBlank())
            require(row.listingId == null || row.listingId.isNotBlank())
            require(row.quoteCurrency.matches(Regex("[A-Z]{3}")))
            require(row.marketValueBase.signum() >= 0)
            total.add(row.marketValueBase)
        }
        require(positionTotal.compareTo(metadata.marketValueBase) == 0) {
            "Position exposures do not reconcile with snapshot market value"
        }
        val cashTotal = performance.cashExposuresBase.fold(BigDecimal.ZERO) { total, row ->
            require(row.currency.matches(Regex("[A-Z]{3}")))
            require(row.marketValueBase.signum() >= 0)
            total.add(row.marketValueBase)
        }
        require(cashTotal.compareTo(metadata.cashValueBase) == 0) {
            "Cash exposures do not reconcile with snapshot cash value"
        }
        require(performance.cashExposuresBase.map { it.currency }.distinct().size ==
            performance.cashExposuresBase.size) { "Duplicate cash currency exposure" }

        val positionKeys = performance.positionExposuresBase.map {
            Triple(it.instrumentId, it.listingId, it.quoteCurrency)
        }
        require(positionKeys.size == positionKeys.toSet().size) { "Duplicate position exposure identity" }
        val priceKeys = performance.marketDataUsed.map {
            Triple(it.instrumentId, it.listingId, it.currency)
        }
        require(positionKeys.toSet() == priceKeys.toSet()) {
            "Position exposures and RAW market observations do not cover the same listings"
        }
        performance.marketDataUsed.forEach { price ->
            require(price.basis == MarketPriceBasis.RAW) { "Only RAW market prices may be persisted" }
            require(price.price.signum() > 0 && price.source.isNotBlank())
            require(price.observedAtEpochMillis >= 0L &&
                price.receivedAtEpochMillis >= price.observedAtEpochMillis)
            require(price.observedAtEpochMillis <= metadata.valuationAtEpochMillis &&
                price.receivedAtEpochMillis <= metadata.valuationAtEpochMillis) {
                "Market observation was not known at valuation time"
            }
            require(metadata.valuationAtEpochMillis - price.observedAtEpochMillis <= metadata.maxDataAgeMillis) {
                "Market observation is stale"
            }
        }
        performance.fxDataUsed.forEach { fx ->
            require(fx.baseCurrency.matches(Regex("[A-Z]{3}")) &&
                fx.quoteCurrency.matches(Regex("[A-Z]{3}")) &&
                fx.baseCurrency != fx.quoteCurrency &&
                fx.rate.signum() > 0 && fx.source.isNotBlank() &&
                fx.observedAtEpochMillis >= 0L &&
                fx.receivedAtEpochMillis >= fx.observedAtEpochMillis)
            require(fx.observedAtEpochMillis <= metadata.valuationAtEpochMillis &&
                fx.receivedAtEpochMillis <= metadata.valuationAtEpochMillis) {
                "FX observation was not known at valuation time"
            }
        }
        val foreignCurrencies = (
            performance.positionExposuresBase.filter { it.marketValueBase.signum() > 0 }
                .map { it.quoteCurrency } +
                performance.cashExposuresBase.filter { it.marketValueBase.signum() > 0 }
                    .map { it.currency }
            ).filter { it != metadata.baseCurrency }.toSet()
        foreignCurrencies.forEach { currency ->
            require(performance.fxDataUsed.any { fx ->
                ((fx.baseCurrency == currency && fx.quoteCurrency == metadata.baseCurrency) ||
                    (fx.baseCurrency == metadata.baseCurrency && fx.quoteCurrency == currency)) &&
                    fx.observedAtEpochMillis <= metadata.valuationAtEpochMillis &&
                    fx.receivedAtEpochMillis <= metadata.valuationAtEpochMillis &&
                    metadata.valuationAtEpochMillis - fx.observedAtEpochMillis <= metadata.maxDataAgeMillis
            }) { "Missing fresh point-in-time FX observation for " + currency }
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
