package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.sqrt

/** Equity observation at a reporting boundary, already expressed in one base currency. */
data class RiskValuationPoint(
    val observedAtEpochMillis: Long,
    val equityBase: BigDecimal,
    /** Net external deposit (+) / withdrawal (-) since the previous valuation. */
    val externalFlowSincePrevious: BigDecimal = BigDecimal.ZERO,
    /**
     * Nominal annualization periods elapsed since the previous point (1.0 for a regular daily
     * series, 2.0 across a one-day gap). The return of a longer interval is scaled by
     * `1/sqrt(periods)` in the volatility, so a gap is not counted as a one-period move.
     */
    val periodsSincePrevious: Double = 1.0
)

data class PortfolioRiskMetrics(
    val periodStartEpochMillis: Long,
    val periodEndEpochMillis: Long,
    val returnSampleCount: Int,
    /** Number of observation intervals treated as one year for annualization. */
    val periodsPerYear: Int,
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
    /** Economic instrument identity; multiple listings may contribute to this asset. */
    val assetId: String,
    val assetClassId: String,
    val quoteCurrency: String,
    val marketValueBase: BigDecimal,
    /** Optional listing identity distinguishes multiple quote currencies for one instrument. */
    val listingId: String? = null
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

/** Complete risk section returned by the reporting domain for one portfolio period. */
data class PortfolioRiskReport(
    val baseCurrency: String,
    val metrics: PortfolioRiskMetrics,
    val concentration: PortfolioExposureConcentration,
    /** UTC days without a snapshot between the first and the last of the daily series. */
    val missingDailyObservations: Int = 0
)

/**
 * Pure reporting calculations. Inputs must be point-in-time valuations/exposures
 * already reconciled and converted into the same portfolio base currency.
 */
object PortfolioRiskMetricsCalculator {
    private val mathContext = MathContext.DECIMAL128
    private val currencyPattern = Regex("[A-Z]{3}")

    fun calculate(
        valuations: List<RiskValuationPoint>,
        periodsPerYear: Int = 252
    ): PortfolioRiskMetrics {
        require(periodsPerYear > 0) { "Annualization frequency must be positive" }
        require(valuations.size >= 3) {
            "Risk volatility requires at least three valuations (two return observations)"
        }

        require(valuations.first().externalFlowSincePrevious.compareTo(BigDecimal.ZERO) == 0) {
            "The first risk valuation cannot include a preceding external flow"
        }
        valuations.forEachIndexed { index, point ->
            require(point.observedAtEpochMillis >= 0L) { "Valuation timestamps cannot be negative" }
            require(point.equityBase.signum() > 0) { "Portfolio equity must be positive" }
            require(point.periodsSincePrevious > 0.0) { "Elapsed periods must be positive" }
            if (index > 0) {
                require(point.observedAtEpochMillis > valuations[index - 1].observedAtEpochMillis) {
                    "Valuation timestamps must be strictly increasing"
                }
            }
        }

        val subperiodFactors = valuations.zipWithNext { previous, current ->
            val investmentValue = current.equityBase.subtract(current.externalFlowSincePrevious)
            require(investmentValue.signum() >= 0) {
                "External flows cannot exceed the ending portfolio equity"
            }
            investmentValue.divide(previous.equityBase, mathContext)
        }
        val returns = subperiodFactors.map { it.toDouble() - 1.0 }
        require(returns.all(Double::isFinite)) { "Periodic returns exceed supported numeric range" }
        val wealthIndex = mutableListOf(BigDecimal.ONE)
        subperiodFactors.forEach { factor ->
            wealthIndex += wealthIndex.last().multiply(factor, mathContext)
        }

        val periodReturns = returns.mapIndexed { index, value ->
            value / sqrt(valuations[index + 1].periodsSincePrevious)
        }
        val mean = periodReturns.average()
        val squaredDeviationSum = periodReturns.sumOf { (it - mean) * (it - mean) }
        val sampleVariance = squaredDeviationSum / (returns.size - 1)
        val annualizedVolatility = sqrt(sampleVariance * periodsPerYear)
        require(annualizedVolatility.isFinite()) { "Annualized volatility exceeds supported numeric range" }

        var peakEquity = wealthIndex.first()
        var peakAt = valuations.first().observedAtEpochMillis
        var maximumDrawdown = BigDecimal.ZERO
        var maximumPeakAt: Long? = null
        var maximumTroughIndex: Int? = null
        var maximumPeakEquity: BigDecimal? = null

        wealthIndex.forEachIndexed { index, value ->
            if (value > peakEquity) {
                peakEquity = value
                peakAt = valuations[index].observedAtEpochMillis
            } else {
                val drawdown = peakEquity.subtract(value)
                    .divide(peakEquity, mathContext)
                if (drawdown > maximumDrawdown) {
                    maximumDrawdown = drawdown
                    maximumPeakAt = peakAt
                    maximumTroughIndex = index
                    maximumPeakEquity = peakEquity
                }
            }
        }

        val troughIndex = maximumTroughIndex
        val recoveryAt = if (troughIndex == null) {
            null
        } else {
            val peakValue = requireNotNull(maximumPeakEquity)
            (troughIndex + 1 until wealthIndex.size)
                .firstOrNull { index -> wealthIndex[index] >= peakValue }
                ?.let { index -> valuations[index].observedAtEpochMillis }
        }
        val recoveryDuration = if (recoveryAt == null) {
            null
        } else {
            recoveryAt - requireNotNull(maximumPeakAt)
        }

        return PortfolioRiskMetrics(
            periodStartEpochMillis = valuations.first().observedAtEpochMillis,
            periodEndEpochMillis = valuations.last().observedAtEpochMillis,
            returnSampleCount = returns.size,
            periodsPerYear = periodsPerYear,
            annualizedVolatility = BigDecimal.valueOf(annualizedVolatility),
            maximumDrawdown = maximumDrawdown,
            maximumDrawdownPeakAtEpochMillis = maximumPeakAt,
            maximumDrawdownTroughAtEpochMillis = troughIndex?.let {
                valuations[it].observedAtEpochMillis
            },
            maximumDrawdownRecoveryAtEpochMillis = recoveryAt,
            maximumDrawdownRecoveryDurationMillis = recoveryDuration
        )
    }

    fun calculateExposureConcentration(
        exposures: List<RiskExposureInput>
    ): PortfolioExposureConcentration {
        require(exposures.isNotEmpty()) { "Exposure observations cannot be empty" }
        exposures.forEach { exposure ->
            require(exposure.assetId.isNotBlank()) { "Asset ID is required" }
            require(exposure.assetClassId.isNotBlank()) { "Verified asset classification is required" }
            require(exposure.listingId == null || exposure.listingId.isNotBlank()) {
                "Listing ID cannot be blank when supplied"
            }
            require(exposure.quoteCurrency.matches(currencyPattern)) {
                "Quote currency must be an uppercase ISO currency code"
            }
            require(exposure.marketValueBase.signum() >= 0) { "Exposure cannot be negative" }
        }
        val exposureIdentities = exposures.map { it.assetId to it.listingId }
        require(exposureIdentities.distinct().size == exposures.size) {
            "Each asset/listing pair must have exactly one exposure observation"
        }

        val total = exposures.fold(BigDecimal.ZERO) { sum, exposure ->
            sum.add(exposure.marketValueBase)
        }
        require(total.signum() > 0) { "Total exposure must be positive" }

        fun shares(grouped: Map<String, BigDecimal>): List<ExposureShare> =
            grouped.map { (id, value) ->
                ExposureShare(
                    id = id,
                    marketValueBase = value,
                    weight = value.divide(total, mathContext)
                )
            }.sortedWith(
                compareByDescending<ExposureShare> { it.marketValueBase }
                    .thenBy { it.id }
            )

        fun aggregate(key: (RiskExposureInput) -> String): List<ExposureShare> {
            val grouped = exposures.groupBy(key).mapValues { (_, rows) ->
                rows.fold(BigDecimal.ZERO) { sum, row -> sum.add(row.marketValueBase) }
            }
            return shares(grouped)
        }

        fun hhi(rows: List<ExposureShare>): BigDecimal =
            rows.fold(BigDecimal.ZERO) { sum, row ->
                sum.add(row.weight.multiply(row.weight, mathContext), mathContext)
            }

        val byAsset = aggregate(RiskExposureInput::assetId)
        val byAssetClass = aggregate(RiskExposureInput::assetClassId)
        val byQuoteCurrency = aggregate(RiskExposureInput::quoteCurrency)

        return PortfolioExposureConcentration(
            totalExposureBase = total,
            byAsset = byAsset,
            byAssetClass = byAssetClass,
            byQuoteCurrency = byQuoteCurrency,
            assetHhi = hhi(byAsset),
            assetClassHhi = hhi(byAssetClass),
            quoteCurrencyHhi = hhi(byQuoteCurrency)
        )
    }
}

/** Assembles the complete, currency-consistent risk section of a portfolio report. */
object PortfolioRiskReportCalculator {
    fun calculate(
        baseCurrency: String,
        valuations: List<RiskValuationPoint>,
        exposures: List<RiskExposureInput>,
        periodsPerYear: Int = 252
    ): PortfolioRiskReport {
        require(baseCurrency.matches(Regex("[A-Z]{3}"))) {
            "Report base currency must be an uppercase ISO currency code"
        }
        return PortfolioRiskReport(
            baseCurrency = baseCurrency,
            metrics = PortfolioRiskMetricsCalculator.calculate(valuations, periodsPerYear),
            concentration = PortfolioRiskMetricsCalculator.calculateExposureConcentration(exposures)
        )
    }
}
