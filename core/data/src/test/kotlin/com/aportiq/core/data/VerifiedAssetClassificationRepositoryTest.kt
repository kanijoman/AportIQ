package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.AssetClass
import com.aportiq.core.domain.ASSET_CLASS_TAXONOMY_VERSION
import com.aportiq.core.domain.ClassificationVerificationMethod
import com.aportiq.core.domain.VerifiedAssetClassification
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VerifiedAssetClassificationRepositoryTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var repository: PortfolioRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = PortfolioRepository(database.portfolioDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun classification(
        assetClass: AssetClass = AssetClass.COMMODITY,
        verifiedAt: Long = 100L,
        validFrom: Long = 0L,
        validTo: Long? = null,
        method: ClassificationVerificationMethod = ClassificationVerificationMethod.USER_CONFIRMED,
        source: String = "USER_CONFIRMATION",
        evidence: String? = null,
        taxonomyVersion: String = ASSET_CLASS_TAXONOMY_VERSION,
        instrumentId: String = "instrument-1"
    ) = VerifiedAssetClassification(
        instrumentId = instrumentId,
        assetClass = assetClass,
        taxonomyVersion = taxonomyVersion,
        sourceId = source,
        verifiedAtEpochMillis = verifiedAt,
        verificationMethod = method,
        evidenceReference = evidence,
        validFromEpochMillis = validFrom,
        validToEpochMillis = validTo
    )

    private suspend fun createInstrument() {
        repository.createPortfolio("Classification", "EUR")
        repository.getOrCreateInstrument("METAL", "USD")
        val created = repository.instruments().single()
        // The helper uses a stable ID for the rest of each test.
        if (created.id != "instrument-1") {
            val dao = database.portfolioDao()
            dao.insertInstrument(
                InstrumentEntity(
                    id = "instrument-1",
                    symbol = "METAL",
                    name = "Metal reference",
                    currency = "USD",
                    assetType = "COMMODITY"
                )
            )
        }
    }

    @Test
    fun storesClassificationAndSelectsItOnlyWhenBothKnowledgeAndEffectiveTimesAllow() = runBlocking {
        createInstrument()
        repository.saveAssetClassification(classification(validFrom = 50L, validTo = 200L))

        assertNull(repository.assetClassificationAsOf("instrument-1", 100L, 99L))
        assertNull(repository.assetClassificationAsOf("instrument-1", 49L, 100L))
        assertEquals(
            AssetClass.COMMODITY,
            repository.assetClassificationAsOf("instrument-1", 100L, 100L)?.assetClass
        )
        assertNull(repository.assetClassificationAsOf("instrument-1", 200L, 100L))
    }

    @Test
    fun laterVerifiedClassificationDoesNotRewriteEarlierKnowledgeOrEffectivePeriods() = runBlocking {
        createInstrument()
        repository.saveAssetClassification(classification(validFrom = 0L))
        repository.saveAssetClassification(
            classification(
                assetClass = AssetClass.FUND,
                verifiedAt = 200L,
                validFrom = 150L,
                method = ClassificationVerificationMethod.OFFICIAL_DOCUMENT,
                source = "OFFICIAL_REFERENCE",
                evidence = "https://example.test/classification"
            )
        )

        assertEquals(
            AssetClass.COMMODITY,
            repository.assetClassificationAsOf("instrument-1", 175L, 150L)?.assetClass
        )
        assertEquals(
            AssetClass.COMMODITY,
            repository.assetClassificationAsOf("instrument-1", 120L, 250L)?.assetClass
        )
        assertEquals(
            AssetClass.FUND,
            repository.assetClassificationAsOf("instrument-1", 175L, 250L)?.assetClass
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsConflictingClassificationsWithSameKnowledgeTimeAndOverlappingValidity() = runBlocking {
        createInstrument()
        repository.saveAssetClassification(classification(validFrom = 0L))
        repository.saveAssetClassification(
            classification(assetClass = AssetClass.FUND, validFrom = 50L, verifiedAt = 100L)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedTaxonomyWithoutPersisting() = runBlocking {
        createInstrument()
        repository.saveAssetClassification(classification(taxonomyVersion = "unknown-taxonomy"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsClassificationForUnknownInstrument() = runBlocking {
        repository.createPortfolio("Classification", "EUR")
        repository.saveAssetClassification(classification())
    }
}
