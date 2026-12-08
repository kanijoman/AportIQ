package com.aportiq.core.domain

import java.math.BigDecimal

/** Equity observation at a reporting boundary, already expressed in one base currency. */
data class RiskValuationPoint(
    val observedAtEpochMillis: Long,
    val equityBase: BigDecimal
)

data class PortfolioRiskMetrics(
    val periodStartEpochMillis: Long,
    val periodEndEpochMillis: Long,
    val returnSampleCount: Int,
    /** Annualized sample standard deviation of simple periodic returns. */
    val annualizedVolatility: BigDecimal,
    /** Largest peak-to-trough loss as a positive fraction. */
    val maximumDrawdown: BigDecimal,
    val maximumDrawdownPeakAtEpochMillis: Long?,
    val maximumDrawdownTroughAtEpochMillis: Long?,
    /** Null when the maximum drawdown has not recovered by the end of the sample. */
    val maximumDrawdownRecoveryAtEpochMillis: Long?,
    /** Peak-to-recovery elapsed time; null when the drawdown remains unrecovered. */
    val maximumDrawdownRecoveryDurationMillis: Long?
)

data class RiskExposureInput(
    val assetId: String,
    val assetClassId: String,
    val quoteCurrency: String,
    val marketValueBase: BigDecimal
)

data class ExposureShare(
    val id: String,
    val marketValueBase: BigDecimal,
    val weight: BigDecimal
)

data class PortfolioExposureConcentration(
    val totalExposureBase: BigDecimal,
    val byAsset: List<ExposureShare>,
    val byAssetClass: List<ExposureShare>,
    val byQuoteCurrency: List<ExposureShare>,
    /** Herfindahl-Hirschman index: sum of squared decimal weights, range (0, 1]. */
    val assetHhi: BigDecimal,
    val assetClassHhi: BigDecimal,
    val quoteCurrencyHhi: BigDecimal
)

/**
 * Pure reporting calculations. Inputs must be point-in-time valuations/exposures
 * already reconciled and converted into the same portfolio base currency.
 */
object PortfolioRiskMetricsCalculator {
    fun calculate(
        valuations: List<RiskValuationPoint>,
        periodsPerYear: Int = 252
    ): PortfolioRiskMetrics {
        throw UnsupportedOperationException("Portfolio risk metrics are not implemented")
    }

    fun calculateExposureConcentration(
        exposures: List<RiskExposureInput>
    ): PortfolioExposureConcentration {
        throw UnsupportedOperationException("Portfolio exposure concentration is not implemented")
    }
}
