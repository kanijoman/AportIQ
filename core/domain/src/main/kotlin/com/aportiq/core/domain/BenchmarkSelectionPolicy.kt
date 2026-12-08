package com.aportiq.core.domain

import java.math.BigDecimal

enum class BenchmarkHorizon { SHORT_TERM, MEDIUM_TERM, LONG_TERM }
enum class BenchmarkReturnVariant { PRICE_RETURN, TOTAL_RETURN, NET_RETURN }

/** Portfolio exposure enriched with explicit geography and point-in-time classification. */
data class BenchmarkExposure(
    val exposureId: String,
    val instrumentId: String,
    val assetClass: AssetClass,
    val geography: String,
    val quoteCurrency: String,
    /** Already reconciled and converted to the portfolio base currency. */
    val marketValueBase: BigDecimal,
    val classification: VerifiedAssetClassification? = null
)

/** A licensed/provider-neutral reference series candidate, not an investable instrument. */
data class BenchmarkReference(
    val id: String,
    val seriesId: String,
    val assetClass: AssetClass,
    val geography: String,
    val currency: String,
    val horizon: BenchmarkHorizon,
    val returnVariant: BenchmarkReturnVariant
)

/** Immutable selection policy. A new policy version is required for any rule change. */
data class BenchmarkSelectionPolicy(
    val id: String,
    val version: String,
    val baseCurrency: String,
    val horizon: BenchmarkHorizon,
    val taxonomyVersion: String = ASSET_CLASS_TAXONOMY_VERSION,
    val references: List<BenchmarkReference>
)

data class BenchmarkAllocation(
    val referenceId: String,
    val marketValueBase: BigDecimal,
    val weight: BigDecimal
)

data class BenchmarkSelectionResult(
    val definition: BenchmarkDefinition,
    val horizon: BenchmarkHorizon,
    val allocations: List<BenchmarkAllocation>,
    val references: List<BenchmarkReference>
)

object BenchmarkSelectionPolicySelector {
    fun select(
        policy: BenchmarkSelectionPolicy,
        exposures: List<BenchmarkExposure>,
        valuationAtEpochMillis: Long
    ): BenchmarkSelectionResult {
        throw UnsupportedOperationException("Benchmark selection policy is not implemented")
    }
}
