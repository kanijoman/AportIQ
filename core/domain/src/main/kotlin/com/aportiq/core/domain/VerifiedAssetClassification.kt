package com.aportiq.core.domain

/** Canonical asset classes used for portfolio risk aggregation. */
enum class CanonicalAssetClass {
    EQUITY,
    FIXED_INCOME,
    PRECIOUS_METAL,
    COMMODITY,
    FUND,
    OTHER
}

/** How the classification was checked and recorded. */
enum class ClassificationVerificationMethod {
    USER_CONFIRMED,
    OFFICIAL_DOCUMENT,
    PROVIDER_CROSS_CHECK
}

/**
 * A point-in-time classification assertion for an instrument.
 *
 * [verifiedAtEpochMillis] is the knowledge/recording time; [validFromEpochMillis]
 * and [validToEpochMillis] describe the effective interval. Keeping both prevents
 * historical reports from using classifications learned only later.
 */
data class VerifiedAssetClassification(
    val instrumentId: String,
    val assetClass: CanonicalAssetClass,
    val source: String,
    val verificationMethod: ClassificationVerificationMethod,
    val evidenceReference: String?,
    val verifiedAtEpochMillis: Long,
    val validFromEpochMillis: Long,
    val validToEpochMillis: Long? = null
) {
    fun isKnownAt(knowledgeTimeEpochMillis: Long): Boolean =
        verifiedAtEpochMillis <= knowledgeTimeEpochMillis

    fun isEffectiveAt(effectiveTimeEpochMillis: Long): Boolean =
        effectiveTimeEpochMillis >= validFromEpochMillis &&
            (validToEpochMillis == null || effectiveTimeEpochMillis < validToEpochMillis)
}

object VerifiedAssetClassificationValidator {
    fun validate(classification: VerifiedAssetClassification) {
        throw UnsupportedOperationException("Verified asset classification validation is not implemented")
    }
}
