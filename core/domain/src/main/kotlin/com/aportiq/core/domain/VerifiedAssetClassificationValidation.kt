package com.aportiq.core.domain

enum class ClassificationVerificationMethod {
    USER_CONFIRMED,
    OFFICIAL_DOCUMENT,
    PROVIDER_CROSS_CHECK,
    LEGACY_REFERENCE
}

object VerifiedAssetClassificationValidator {
    fun validate(classification: VerifiedAssetClassification) {
        throw UnsupportedOperationException("Verified asset classification validation is not implemented")
    }
}
