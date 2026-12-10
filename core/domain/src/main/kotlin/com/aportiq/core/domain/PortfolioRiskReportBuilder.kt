package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Builds a risk report from complete, point-in-time portfolio performance snapshots.
 *
 * The history must use one base currency and one FX policy. Metrics are computed on a
 * daily series: the last snapshot of each UTC day, optionally limited to the last
 * [windowDays] days. Days without a snapshot (a phone off, Doze) are accepted and
 * reported in [PortfolioRiskReport.missingDailyObservations] instead of invalidating
 * the history. It does not derive prices, FX or classifications; it verifies that
 * the supplied snapshots and current exposure inputs reconcile.
 */
object PortfolioRiskReportBuilder {
    fun calculate(
        snapshots: List<PortfolioPerformanceSnapshot>,
        classifications: Map<String, VerifiedAssetClassification>,
        knowledgeAtEpochMillis: Long,
        periodsPerYear: Int = 252,
        maxDataAgeMillis: Long = 7L * 24L * 60L * 60L * 1000L,
        maxSnapshotAgeMillis: Long? = null,
        windowDays: Int? = null
    ): PortfolioRiskReport {
        require(windowDays == null || windowDays > 0) { "Risk window must be a positive number of days" }
        require(knowledgeAtEpochMillis >= 0L) { "Report knowledge timestamp cannot be negative" }
        require(maxDataAgeMillis >= 0L) { "Maximum data age cannot be negative" }
        require(snapshots.size >= 3) { "Risk report requires at least three complete valuations" }

        val first = snapshots.first()
        require(first.baseCurrency.matches(Regex("[A-Z]{3}"))) { "Invalid portfolio base currency" }
        require(first.fxSelectionPolicyVersion.isNotBlank()) { "FX selection policy version is required" }

        snapshots.forEachIndexed { index, snapshot ->
            require(snapshot.baseCurrency == first.baseCurrency) {
                "All historical valuations must use the same base currency"
            }
            require(snapshot.fxSelectionPolicyVersion == first.fxSelectionPolicyVersion) {
                "FX selection policy cannot change within one risk history"
            }
            require(snapshot.valuationAtEpochMillis >= 0L) { "Valuation timestamp cannot be negative" }
            require(snapshot.valuationAtEpochMillis <= knowledgeAtEpochMillis) {
                "A valuation cannot be later than the report knowledge timestamp"
            }
            if (index > 0) {
                val previous = snapshots[index - 1]
                require(snapshot.valuationAtEpochMillis > previous.valuationAtEpochMillis) {
                    "Valuation timestamps must be strictly increasing"
                }
            }

            val positionTotal = snapshot.positionExposuresBase.fold(BigDecimal.ZERO) { total, exposure ->
                require(exposure.instrumentId.isNotBlank()) { "Position exposure instrument ID is required" }
                require(exposure.quoteCurrency.matches(Regex("[A-Z]{3}"))) {
                    "Position exposure quote currency is invalid"
                }
                require(exposure.marketValueBase.signum() >= 0) { "Position exposure cannot be negative" }
                total.add(exposure.marketValueBase)
            }
            require(positionTotal.compareTo(snapshot.marketValueBase) == 0) {
                "Position exposure breakdown does not reconcile with market value"
            }

            val cashTotal = snapshot.cashExposuresBase.fold(BigDecimal.ZERO) { total, exposure ->
                require(exposure.currency.matches(Regex("[A-Z]{3}"))) { "Cash exposure currency is invalid" }
                require(exposure.marketValueBase.signum() >= 0) { "Cash exposure cannot be negative" }
                total.add(exposure.marketValueBase)
            }
            require(cashTotal.compareTo(snapshot.cashValueBase) == 0) {
                "Cash exposure breakdown does not reconcile with cash value"
            }
            require(snapshot.totalEquityBase.compareTo(snapshot.marketValueBase.add(snapshot.cashValueBase)) == 0) {
                "Total equity does not reconcile with cash and market value"
            }

            val positionKeys = snapshot.positionExposuresBase.map {
                Triple(it.instrumentId, it.listingId, it.quoteCurrency)
            }
            require(positionKeys.size == positionKeys.toSet().size) {
                "Position exposure contains duplicate instrument/listing identities"
            }
            val priceKeys = snapshot.marketDataUsed.map {
                Triple(it.instrumentId, it.listingId, it.currency)
            }
            require(positionKeys.toSet() == priceKeys.toSet()) {
                "Position exposures and market observations do not cover the same held listings"
            }
            snapshot.marketDataUsed.forEach { price ->
                require(price.basis == MarketPriceBasis.RAW) { "Risk valuation requires RAW market prices" }
                require(price.observedAtEpochMillis >= 0L &&
                    price.receivedAtEpochMillis >= price.observedAtEpochMillis
                ) { "Market observation receipt timestamp is invalid" }
                require(price.observedAtEpochMillis <= snapshot.valuationAtEpochMillis &&
                    price.receivedAtEpochMillis <= snapshot.valuationAtEpochMillis
                ) { "Market observation was not known at valuation time" }
                require(snapshot.valuationAtEpochMillis - price.observedAtEpochMillis <= maxDataAgeMillis) {
                    "Market observation is stale for risk reporting"
                }
            }
            snapshot.fxDataUsed.forEach { fx ->
                require(fx.baseCurrency.matches(Regex("[A-Z]{3}")) &&
                    fx.quoteCurrency.matches(Regex("[A-Z]{3}")) &&
                    fx.baseCurrency != fx.quoteCurrency &&
                    fx.rate.signum() > 0 &&
                    fx.source.isNotBlank() &&
                    fx.observedAtEpochMillis >= 0L &&
                    fx.receivedAtEpochMillis >= fx.observedAtEpochMillis
                ) { "FX observation metadata or receipt chronology is invalid" }
                require(fx.observedAtEpochMillis <= snapshot.valuationAtEpochMillis &&
                    fx.receivedAtEpochMillis <= snapshot.valuationAtEpochMillis
                ) { "FX observation was not known at valuation time" }
            }
            val nonZeroExposureCurrencies = (
                snapshot.positionExposuresBase
                    .filter { it.marketValueBase.signum() != 0 }
                    .map { it.quoteCurrency } +
                    snapshot.cashExposuresBase
                        .filter { it.marketValueBase.signum() != 0 }
                        .map { it.currency }
                ).filter { it != snapshot.baseCurrency }.toSet()
            nonZeroExposureCurrencies.forEach { currency ->
                require(snapshot.fxDataUsed.any { fx ->
                    val directOrInverse =
                        (fx.baseCurrency == currency && fx.quoteCurrency == snapshot.baseCurrency) ||
                            (fx.baseCurrency == snapshot.baseCurrency && fx.quoteCurrency == currency)
                    directOrInverse &&
                        fx.observedAtEpochMillis <= snapshot.valuationAtEpochMillis &&
                        fx.receivedAtEpochMillis <= snapshot.valuationAtEpochMillis &&
                        snapshot.valuationAtEpochMillis - fx.observedAtEpochMillis <= maxDataAgeMillis
                }) {
                    "Missing point-in-time FX observation for ${currency}/${snapshot.baseCurrency} in valuation snapshot"
                }
            }
        }

        val latest = snapshots.last()
        maxSnapshotAgeMillis?.let { maximumAge ->
            require(maximumAge > 0L) { "Maximum current snapshot age must be positive" }
            require(knowledgeAtEpochMillis >= latest.valuationAtEpochMillis &&
                knowledgeAtEpochMillis - latest.valuationAtEpochMillis <= maximumAge) {
                "Latest risk snapshot is stale for a current portfolio report"
            }
        }
        val exposures = buildList {
            latest.positionExposuresBase.forEach { position ->
                val classification = classifications[position.instrumentId]
                    ?: throw IllegalArgumentException(
                        "Missing verified asset classification for ${position.instrumentId}"
                    )
                VerifiedAssetClassificationValidator.validate(classification)
                require(classification.instrumentId == position.instrumentId) {
                    "Asset classification does not match the held instrument"
                }
                require(classification.isKnownAt(knowledgeAtEpochMillis)) {
                    "Asset classification was not known at the report knowledge timestamp"
                }
                require(classification.isEffectiveAt(latest.valuationAtEpochMillis)) {
                    "Asset classification was not effective at the latest valuation"
                }
                require(classification.assetClass != AssetClass.CASH) {
                    "Cash must be represented by an explicit cash exposure, not an instrument classification"
                }
                add(
                    RiskExposureInput(
                        assetId = "instrument:${position.instrumentId}",
                        assetClassId = classification.assetClass.name,
                        quoteCurrency = position.quoteCurrency,
                        marketValueBase = position.marketValueBase,
                        listingId = position.listingId
                    )
                )
            }
            latest.cashExposuresBase.forEach { cash ->
                add(
                    RiskExposureInput(
                        assetId = "cash:${cash.currency}",
                        assetClassId = AssetClass.CASH.name,
                        quoteCurrency = cash.currency,
                        marketValueBase = cash.marketValueBase
                    )
                )
            }
        }

        val daily = dailySeries(snapshots, windowDays)
        require(daily.size >= 3) { "Risk report requires at least three daily valuations" }
        val metrics = PortfolioRiskMetricsCalculator.calculate(
            valuations = daily.mapIndexed { index, snapshot ->
                val flowSincePrevious = if (index == 0) {
                    BigDecimal.ZERO
                } else {
                    snapshot.externalFlowsBase.subtract(daily[index - 1].externalFlowsBase)
                }
                RiskValuationPoint(
                    observedAtEpochMillis = snapshot.valuationAtEpochMillis,
                    equityBase = snapshot.totalEquityBase,
                    externalFlowSincePrevious = flowSincePrevious,
                    periodsSincePrevious = if (index == 0) 1.0 else {
                        (utcDay(snapshot) - utcDay(daily[index - 1])).toDouble()
                    }
                )
            },
            periodsPerYear = periodsPerYear
        )
        return PortfolioRiskReport(
            baseCurrency = latest.baseCurrency,
            metrics = metrics,
            concentration = PortfolioRiskMetricsCalculator.calculateExposureConcentration(exposures),
            missingDailyObservations = missingDays(daily)
        )
    }

    private fun utcDay(snapshot: PortfolioPerformanceSnapshot) =
        Math.floorDiv(snapshot.valuationAtEpochMillis, MILLIS_PER_DAY)

    private fun dailySeries(
        snapshots: List<PortfolioPerformanceSnapshot>,
        windowDays: Int?
    ): List<PortfolioPerformanceSnapshot> {
        val lastPerDay = snapshots.groupBy(::utcDay).map { (_, sameDay) -> sameDay.last() }
        val lastDay = utcDay(lastPerDay.last())
        return if (windowDays == null) lastPerDay else lastPerDay.filter { utcDay(it) >= lastDay - windowDays }
    }

    private fun missingDays(daily: List<PortfolioPerformanceSnapshot>): Int =
        (utcDay(daily.last()) - utcDay(daily.first()) + 1 - daily.size).toInt()

    private const val MILLIS_PER_DAY = 86_400_000L
}
