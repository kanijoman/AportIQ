package com.aportiq.core.domain

enum class ClassificationVerificationMethod {
    USER_CONFIRMED,
    OFFICIAL_DOCUMENT,
    PROVIDER_CROSS_CHECK,
    LEGACY_REFERENCE
}

object VerifiedAssetClassificationValidator {
    fun validate(classification: VerifiedAssetClassification) {
        require(classification.instrumentId.isNotBlank()) { "Classification instrument ID is required" }
        require(classification.assetClass in AssetClass.entries) { "Unsupported canonical asset class" }
        require(classification.taxonomyVersion == ASSET_CLASS_TAXONOMY_VERSION) {
            "Classification taxonomy version is not supported"
        }
        require(classification.sourceId.isNotBlank()) { "Classification source ID is required" }
        require(classification.verifiedAtEpochMillis >= 0L) { "Classification verification timestamp is invalid" }
        require(classification.validFromEpochMillis >= 0L) { "Classification effective start is invalid" }
        require(
            classification.validToEpochMillis == null ||
                classification.validToEpochMillis > classification.validFromEpochMillis
        ) { "Classification effective interval must be non-empty" }

        classification.evidenceReference?.let { reference ->
            require(reference.startsWith("https://")) { "Classification evidence must use HTTPS" }
        }
        if (classification.verificationMethod == ClassificationVerificationMethod.OFFICIAL_DOCUMENT ||
            classification.verificationMethod == ClassificationVerificationMethod.PROVIDER_CROSS_CHECK
        ) {
            require(!classification.evidenceReference.isNullOrBlank()) {
                "External classification verification requires an HTTPS evidence reference"
            }
        }
    }
}
