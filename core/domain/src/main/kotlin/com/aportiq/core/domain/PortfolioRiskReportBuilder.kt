package com.aportiq.core.domain

/**
 * Builds a risk report from complete, point-in-time portfolio performance snapshots.
 * The history must use a single base currency, one FX policy and a regular cadence.
 */
object PortfolioRiskReportBuilder {
    fun calculate(
        snapshots: List<PortfolioPerformanceSnapshot>,
        classifications: Map<String, VerifiedAssetClassification>,
        knowledgeAtEpochMillis: Long,
        periodsPerYear: Int = 252
    ): PortfolioRiskReport {
        throw UnsupportedOperationException("Portfolio risk report assembly is not implemented")
    }
}
