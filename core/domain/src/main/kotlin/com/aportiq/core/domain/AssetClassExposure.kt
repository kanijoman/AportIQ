package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Controlled AportIQ taxonomy. Deliberately excludes UNKNOWN/OTHER: an
 * instrument without a defensible classification must not be assigned a
 * catch-all class to bypass a concentration limit.
 */
enum class AssetClass {
    EQUITY,
    FIXED_INCOME,
    COMMODITY,
    CASH,
    REAL_ESTATE,
    FUND,
    DERIVATIVE,
    CRYPTO_ASSET
}

/** Stable taxonomy identifier retained with classification and policy snapshots. */
const val ASSET_CLASS_TAXONOMY_VERSION = "aportiq-1"

/**
 * Classification backed by an independently verified instrument reference.
 * A provider price/ticker/name is not sufficient evidence by itself.
 */
data class VerifiedAssetClassification(
    /** Instrument identity to which this verified classification is bound. */
    val instrumentId: String,
    val assetClass: AssetClass,
    val taxonomyVersion: String,
    val sourceId: String,
    val verifiedAtEpochMillis: Long,
    val verificationMethod: ClassificationVerificationMethod = ClassificationVerificationMethod.LEGACY_REFERENCE,
    val evidenceReference: String? = null,
    /** Effective interval is independent from when the classification became known. */
    val validFromEpochMillis: Long = verifiedAtEpochMillis,
    val validToEpochMillis: Long? = null
) {
    fun isKnownAt(knowledgeTimeEpochMillis: Long): Boolean =
        verifiedAtEpochMillis <= knowledgeTimeEpochMillis

    fun isEffectiveAt(effectiveTimeEpochMillis: Long): Boolean =
        effectiveTimeEpochMillis >= validFromEpochMillis &&
            (validToEpochMillis == null || effectiveTimeEpochMillis < validToEpochMillis)
}

/** Global hard cap applied to projected exposure for each canonical asset class. */
data class AssetClassExposureGuardrails(
    val maxExposurePct: BigDecimal,
    val taxonomyVersion: String
)
