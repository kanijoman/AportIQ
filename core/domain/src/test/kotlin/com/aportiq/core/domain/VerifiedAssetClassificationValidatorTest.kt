package com.aportiq.core.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifiedAssetClassificationValidatorTest {
    private fun classification(
        method: ClassificationVerificationMethod = ClassificationVerificationMethod.USER_CONFIRMED,
        source: String = "USER_CONFIRMATION",
        evidence: String? = null,
        verifiedAt: Long = 100L,
        validFrom: Long = 50L,
        validTo: Long? = 200L
    ) = VerifiedAssetClassification(
        instrumentId = "instrument-1",
        assetClass = CanonicalAssetClass.PRECIOUS_METAL,
        source = source,
        verificationMethod = method,
        evidenceReference = evidence,
        verifiedAtEpochMillis = verifiedAt,
        validFromEpochMillis = validFrom,
        validToEpochMillis = validTo
    )

    @Test
    fun acceptsUserConfirmedClassificationAndKeepsKnowledgeTimeSeparateFromEffectiveTime() {
        val value = classification()
        VerifiedAssetClassificationValidator.validate(value)

        assertTrue(value.isKnownAt(100L))
        assertFalse(value.isKnownAt(99L))
        assertTrue(value.isEffectiveAt(50L))
        assertTrue(value.isEffectiveAt(199L))
        assertFalse(value.isEffectiveAt(200L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankInstrumentId() {
        VerifiedAssetClassificationValidator.validate(classification().copy(instrumentId = " "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankSource() {
        VerifiedAssetClassificationValidator.validate(classification().copy(source = " "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeVerificationTimestamp() {
        VerifiedAssetClassificationValidator.validate(classification(verifiedAt = -1L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyEffectiveInterval() {
        VerifiedAssetClassificationValidator.validate(
            classification(validFrom = 200L, validTo = 200L)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun officialEvidenceRequiresHttpsReference() {
        VerifiedAssetClassificationValidator.validate(
            classification(
                method = ClassificationVerificationMethod.OFFICIAL_DOCUMENT,
                source = "EXCHANGE_NOTICE",
                evidence = "http://example.test/document"
            )
        )
    }

    @Test
    fun officialEvidenceAcceptsHttpsReference() {
        VerifiedAssetClassificationValidator.validate(
            classification(
                method = ClassificationVerificationMethod.OFFICIAL_DOCUMENT,
                source = "EXCHANGE_NOTICE",
                evidence = "https://example.test/document"
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEvidenceReferenceForUserConfirmationWhenNotHttps() {
        VerifiedAssetClassificationValidator.validate(
            classification(evidence = "file:///private/document")
        )
    }
}
