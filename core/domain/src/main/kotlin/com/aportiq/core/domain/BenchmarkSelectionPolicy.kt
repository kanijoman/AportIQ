package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

enum class BenchmarkHorizon { SHORT_TERM, MEDIUM_TERM, LONG_TERM }
enum class BenchmarkReturnVariant { PRICE_RETURN, TOTAL_RETURN, NET_RETURN }
enum class BenchmarkGeographyBasis {
    LISTING_MARKET, ISSUER_DOMICILE, REVENUE_EXPOSURE, COMMODITY_MARKET, CASH_CURRENCY_AREA, USER_DEFINED
}

/** Portfolio exposure enriched with explicit geography and point-in-time classification. */
data class BenchmarkExposure(
    val exposureId: String,
    val instrumentId: String,
    val assetClass: AssetClass,
    val geographyBasis: BenchmarkGeographyBasis,
    val geography: String,
    val geographySourceId: String,
    val geographyKnownAtEpochMillis: Long,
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
    val geographyBasis: BenchmarkGeographyBasis,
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
    val policyVersion: String,
    val selectionAtEpochMillis: Long,
    val compositionFingerprint: String,
    val horizon: BenchmarkHorizon,
    val allocations: List<BenchmarkAllocation>,
    val references: List<BenchmarkReference>
)

object BenchmarkSelectionPolicySelector {
    private data class BucketKey(
        val assetClass: AssetClass,
        val geographyBasis: BenchmarkGeographyBasis,
        val geography: String,
        val currency: String
    )

    private val currencyPattern = Regex("[A-Z]{3}")
    private val geographyPattern = Regex("[A-Z][A-Z0-9_-]{1,15}")

    /**
     * Selects exactly one reference for each held exposure bucket. Geography,
     * quote currency and classification are explicit inputs; no ticker/name,
     * region, currency or broad-market fallback is inferred.
     *
     * The selection timestamp must be the beginning of the comparison period.
     * Its fingerprint is retained in the benchmark definition version so a
     * later holdings/policy change cannot silently rewrite a historical baseline.
     */
    fun select(
        policy: BenchmarkSelectionPolicy,
        exposures: List<BenchmarkExposure>,
        valuationAtEpochMillis: Long
    ): BenchmarkSelectionResult {
        require(policy.id.isNotBlank()) { "Benchmark policy ID is required" }
        require(policy.version.isNotBlank()) { "Benchmark policy version is required" }
        require(policy.baseCurrency.matches(currencyPattern)) { "Benchmark base currency is invalid" }
        require(policy.taxonomyVersion == ASSET_CLASS_TAXONOMY_VERSION) {
            "Benchmark policy taxonomy version is not supported"
        }
        require(valuationAtEpochMillis >= 0L) { "Benchmark valuation timestamp is invalid" }
        require(exposures.isNotEmpty()) { "Benchmark selection requires portfolio exposures" }
        require(policy.references.isNotEmpty()) { "Benchmark policy requires reference series" }

        validateReferences(policy)

        require(exposures.all { it.exposureId.isNotBlank() && it.instrumentId.isNotBlank() }) {
            "Benchmark exposure and instrument IDs are required"
        }
        require(exposures.map(BenchmarkExposure::exposureId).distinct().size == exposures.size) {
            "Benchmark exposure IDs must be unique"
        }

        exposures.forEach { exposure ->
            require(exposure.geography.matches(geographyPattern)) {
                "Benchmark exposure geography must be an explicit uppercase region code"
            }
            require(exposure.geographySourceId.isNotBlank()) {
                "Benchmark exposure geography source is required"
            }
            require(exposure.geographyKnownAtEpochMillis in 0L..valuationAtEpochMillis) {
                "Benchmark exposure geography must have been known at selection time"
            }
            require(exposure.quoteCurrency.matches(currencyPattern)) {
                "Benchmark exposure quote currency is invalid"
            }
            require(exposure.marketValueBase.signum() > 0) {
                "Benchmark exposure value must be positive"
            }
            validateClassification(exposure, policy.taxonomyVersion, valuationAtEpochMillis)
        }

        val referencesByBucket = policy.references.associateBy {
            BucketKey(it.assetClass, it.geographyBasis, it.geography, it.currency)
        }
        val valueByReference = linkedMapOf<String, BigDecimal>()
        exposures.forEach { exposure ->
            val key = BucketKey(
                exposure.assetClass, exposure.geographyBasis, exposure.geography, exposure.quoteCurrency
            )
            val reference = referencesByBucket[key]
                ?: throw IllegalArgumentException(
                    "No benchmark reference for ${key.assetClass}/${key.geography}/${key.currency} " +
                        "at horizon ${policy.horizon}"
                )
            valueByReference[reference.id] = (valueByReference[reference.id] ?: BigDecimal.ZERO)
                .add(exposure.marketValueBase)
        }

        val totalValue = valueByReference.values.fold(BigDecimal.ZERO, BigDecimal::add)
        require(totalValue.signum() > 0) { "Benchmark exposure total must be positive" }

        val weighted = valueByReference.entries
            .sortedWith(compareByDescending<Map.Entry<String, BigDecimal>> { it.value }
                .thenBy { it.key })
        val provisionalWeights = weighted.map { it.value.divide(totalValue, MathContext.DECIMAL128) }
        val provisionalTotal = provisionalWeights.fold(BigDecimal.ZERO, BigDecimal::add)
        // Put the rounding residual on the largest allocation, not on a tiny
        // component that could otherwise become zero or negative.
        val adjustedWeights = provisionalWeights.toMutableList()
        adjustedWeights[0] = adjustedWeights[0].add(BigDecimal.ONE.subtract(provisionalTotal))

        val calculated = weighted.mapIndexed { index, entry ->
            val weight = adjustedWeights[index]
            require(weight.signum() > 0) { "Benchmark allocation weight must be positive" }
            BenchmarkAllocation(entry.key, entry.value, weight)
        }.sortedBy(BenchmarkAllocation::referenceId)

        val referencesById = policy.references.associateBy(BenchmarkReference::id)
        val selectedReferences = calculated.map { referencesById.getValue(it.referenceId) }
        val fingerprint = fingerprint(
            policy, exposures, selectedReferences, calculated, valuationAtEpochMillis
        )
        val definition = BenchmarkDefinition(
            id = policy.id,
            version = "${policy.version}@$valuationAtEpochMillis-$fingerprint",
            baseCurrency = policy.baseCurrency,
            components = calculated.map { BenchmarkComponent(it.referenceId, it.weight) }
        )
        return BenchmarkSelectionResult(
            definition = definition,
            policyVersion = policy.version,
            selectionAtEpochMillis = valuationAtEpochMillis,
            compositionFingerprint = fingerprint,
            horizon = policy.horizon,
            allocations = calculated,
            references = selectedReferences
        )
    }

    private fun validateReferences(policy: BenchmarkSelectionPolicy) {
        val references = policy.references
        require(references.all {
            it.id.isNotBlank() && it.seriesId.isNotBlank()
        }) { "Benchmark reference IDs and series IDs are required" }
        require(references.map(BenchmarkReference::id).distinct().size == references.size) {
            "Benchmark reference IDs must be unique"
        }
        require(references.map(BenchmarkReference::seriesId).distinct().size == references.size) {
            "Benchmark series IDs must be unique within a policy"
        }
        require(references.all { it.horizon == policy.horizon }) {
            "Benchmark reference horizon must match the selection policy"
        }
        require(references.all {
            it.geography.matches(geographyPattern) && it.currency.matches(currencyPattern)
        }) { "Benchmark reference geography or currency is invalid" }
        val keys = references.map { BucketKey(it.assetClass, it.geographyBasis, it.geography, it.currency) }
        require(keys.distinct().size == keys.size) {
            "Benchmark policy contains ambiguous references for the same exposure bucket"
        }
    }

    private fun validateClassification(
        exposure: BenchmarkExposure,
        taxonomyVersion: String,
        valuationAtEpochMillis: Long
    ) {
        if (exposure.assetClass == AssetClass.CASH) {
            require(exposure.classification == null) {
                "Cash exposure uses an explicit cash classification, not an instrument classification"
            }
            return
        }

        val classification = exposure.classification
            ?: throw IllegalArgumentException("Verified asset classification is required for ${exposure.instrumentId}")
        VerifiedAssetClassificationValidator.validate(classification)
        require(classification.instrumentId == exposure.instrumentId) {
            "Benchmark classification belongs to a different instrument"
        }
        require(classification.assetClass == exposure.assetClass) {
            "Benchmark exposure class does not match its verified classification"
        }
        require(classification.taxonomyVersion == taxonomyVersion) {
            "Benchmark classification taxonomy does not match policy taxonomy"
        }
        require(classification.isKnownAt(valuationAtEpochMillis) &&
            classification.isEffectiveAt(valuationAtEpochMillis)) {
            "Benchmark classification was not both known and effective at valuation time"
        }
    }

    private fun fingerprint(
        policy: BenchmarkSelectionPolicy,
        exposures: List<BenchmarkExposure>,
        references: List<BenchmarkReference>,
        allocations: List<BenchmarkAllocation>,
        selectionAtEpochMillis: Long
    ): String {
        val canonical = buildString {
            fun part(value: String) {
                append(value.length).append(':').append(value).append(';')
            }
            part(policy.id)
            part(policy.version)
            part(policy.baseCurrency)
            part(policy.horizon.name)
            part(policy.taxonomyVersion)
            part(selectionAtEpochMillis.toString())
            exposures.sortedBy(BenchmarkExposure::exposureId).forEach { exposure ->
                part(exposure.exposureId)
                part(exposure.instrumentId)
                part(exposure.assetClass.name)
                part(exposure.geographyBasis.name)
                part(exposure.geography)
                part(exposure.geographySourceId)
                part(exposure.geographyKnownAtEpochMillis.toString())
                part(exposure.quoteCurrency)
                part(exposure.marketValueBase.stripTrailingZeros().toPlainString())
                val classification = exposure.classification
                part(classification?.instrumentId.orEmpty())
                part(classification?.assetClass?.name.orEmpty())
                part(classification?.taxonomyVersion.orEmpty())
                part(classification?.sourceId.orEmpty())
                part(classification?.verifiedAtEpochMillis?.toString().orEmpty())
                part(classification?.verificationMethod?.name.orEmpty())
                part(classification?.evidenceReference.orEmpty())
                part(classification?.validFromEpochMillis?.toString().orEmpty())
                part(classification?.validToEpochMillis?.toString().orEmpty())
            }
            references.sortedBy(BenchmarkReference::id).forEach { reference ->
                part(reference.id)
                part(reference.seriesId)
                part(reference.assetClass.name)
                part(reference.geographyBasis.name)
                part(reference.geography)
                part(reference.currency)
                part(reference.horizon.name)
                part(reference.returnVariant.name)
            }
            allocations.sortedBy(BenchmarkAllocation::referenceId).forEach { allocation ->
                part(allocation.referenceId)
                part(allocation.marketValueBase.stripTrailingZeros().toPlainString())
                part(allocation.weight.stripTrailingZeros().toPlainString())
            }
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }
}
