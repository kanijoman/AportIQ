package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BenchmarkSelectionPolicyTest {
    private fun d(value: String) = BigDecimal(value)
    private val valuationAt = 1_000L

    private fun classification(
        instrumentId: String,
        assetClass: AssetClass = AssetClass.EQUITY,
        verifiedAt: Long = 500L,
        validFrom: Long = 0L,
        validTo: Long? = null
    ) = VerifiedAssetClassification(
        instrumentId = instrumentId,
        assetClass = assetClass,
        taxonomyVersion = ASSET_CLASS_TAXONOMY_VERSION,
        sourceId = "manual-reference",
        verifiedAtEpochMillis = verifiedAt,
        verificationMethod = ClassificationVerificationMethod.USER_CONFIRMED,
        validFromEpochMillis = validFrom,
        validToEpochMillis = validTo
    )

    private fun geographyBasis(assetClass: AssetClass) = when (assetClass) {
        AssetClass.CASH -> BenchmarkGeographyBasis.CASH_CURRENCY_AREA
        AssetClass.COMMODITY -> BenchmarkGeographyBasis.COMMODITY_MARKET
        else -> BenchmarkGeographyBasis.ISSUER_DOMICILE
    }

    private fun reference(
        id: String,
        assetClass: AssetClass,
        geography: String,
        currency: String,
        seriesId: String = "series-$id"
    ) = BenchmarkReference(
        id = id,
        seriesId = seriesId,
        assetClass = assetClass,
        geographyBasis = geographyBasis(assetClass),
        geography = geography,
        currency = currency,
        horizon = BenchmarkHorizon.MEDIUM_TERM,
        returnVariant = BenchmarkReturnVariant.NET_RETURN
    )

    private val policy = BenchmarkSelectionPolicy(
        id = "balanced-eur",
        version = "3",
        baseCurrency = "EUR",
        horizon = BenchmarkHorizon.MEDIUM_TERM,
        references = listOf(
            reference("us-equity", AssetClass.EQUITY, "US", "USD"),
            reference("europe-equity", AssetClass.EQUITY, "EUROPE", "EUR"),
            reference("gold", AssetClass.COMMODITY, "GLOBAL", "EUR"),
            reference("euro-cash", AssetClass.CASH, "EURO_AREA", "EUR")
        )
    )

    private fun exposure(
        id: String,
        instrumentId: String,
        assetClass: AssetClass,
        geography: String,
        currency: String,
        value: String,
        verified: VerifiedAssetClassification? = null
    ) = BenchmarkExposure(
        exposureId = id,
        instrumentId = instrumentId,
        assetClass = assetClass,
        geographyBasis = geographyBasis(assetClass),
        geography = geography,
        geographySourceId = "geo-map-$id",
        geographyKnownAtEpochMillis = 500L,
        quoteCurrency = currency,
        marketValueBase = d(value),
        classification = verified
    )

    @Test
    fun selectsReferencesByClassGeographyCurrencyAndHorizonAndWeightsByPortfolioValue() {
        val result = BenchmarkSelectionPolicySelector.select(
            policy,
            listOf(
                exposure("us", "us-stock", AssetClass.EQUITY, "US", "USD", "600",
                    classification("us-stock")),
                exposure("eu", "eu-stock", AssetClass.EQUITY, "EUROPE", "EUR", "200",
                    classification("eu-stock")),
                exposure("metal", "gold-etp", AssetClass.COMMODITY, "GLOBAL", "EUR", "100",
                    classification("gold-etp", AssetClass.COMMODITY)),
                exposure("cash", "cash-eur", AssetClass.CASH, "EURO_AREA", "EUR", "100")
            ),
            valuationAt
        )

        assertEquals("balanced-eur", result.definition.id)
        assertEquals("3@1000-${result.compositionFingerprint}", result.definition.version)
        assertEquals("3", result.policyVersion)
        assertEquals(valuationAt, result.selectionAtEpochMillis)
        assertEquals(64, result.compositionFingerprint.length)
        assertEquals("EUR", result.definition.baseCurrency)
        assertEquals(BenchmarkHorizon.MEDIUM_TERM, result.horizon)
        assertEquals(
            listOf("euro-cash", "europe-equity", "gold", "us-equity"),
            result.definition.components.map { it.componentId }
        )
        val weights = result.definition.components.associate { it.componentId to it.weight }
        assertEquals(0, weights.getValue("us-equity").compareTo(d("0.6")))
        assertEquals(0, weights.getValue("europe-equity").compareTo(d("0.2")))
        assertEquals(0, weights.getValue("gold").compareTo(d("0.1")))
        assertEquals(0, weights.getValue("euro-cash").compareTo(d("0.1")))
        assertEquals(d("1000"), result.allocations.fold(BigDecimal.ZERO) { total, row ->
            total.add(row.marketValueBase)
        })
    }

    @Test
    fun combinesDifferentExposuresMappedToTheSameReference() {
        val sameReferencePolicy = policy.copy(references = listOf(
            reference("equity-europe", AssetClass.EQUITY, "EUROPE", "EUR")
        ))
        val result = BenchmarkSelectionPolicySelector.select(
            sameReferencePolicy,
            listOf(
                exposure("one", "one", AssetClass.EQUITY, "EUROPE", "EUR", "30",
                    classification("one")),
                exposure("two", "two", AssetClass.EQUITY, "EUROPE", "EUR", "70",
                    classification("two"))
            ),
            valuationAt
        )
        assertEquals(1, result.definition.components.size)
        assertEquals(0, result.definition.components.single().weight.compareTo(BigDecimal.ONE))
    }

    @Test
    fun requiresVerifiedClassificationForEveryNonCashExposureAtValuationTime() {
        val base = exposure("stock", "stock", AssetClass.EQUITY, "US", "USD", "100")
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(policy, listOf(base), valuationAt)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(policy, listOf(
                base.copy(classification = classification("another-instrument"))
            ), valuationAt)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(policy, listOf(
                base.copy(classification = classification("stock", verifiedAt = valuationAt + 1))
            ), valuationAt)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(policy, listOf(
                base.copy(classification = classification("stock", validFrom = valuationAt + 1))
            ), valuationAt)
        }
    }

    @Test
    fun rejectsUnmatchedGeographyCurrencyOrHorizonInsteadOfFallingBack() {
        val usStock = exposure("stock", "stock", AssetClass.EQUITY, "US", "USD", "100",
            classification("stock"))
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy.copy(references = policy.references.filterNot { it.id == "us-equity" }),
                listOf(usStock), valuationAt
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy.copy(references = listOf(reference(
                    "us-equity", AssetClass.EQUITY, "US", "EUR"
                ))),
                listOf(usStock), valuationAt
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy.copy(references = listOf(reference(
                    "us-equity", AssetClass.EQUITY, "US", "USD"
                ).copy(horizon = BenchmarkHorizon.LONG_TERM))),
                listOf(usStock), valuationAt
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy,
                listOf(usStock.copy(geographyBasis = BenchmarkGeographyBasis.REVENUE_EXPOSURE)),
                valuationAt
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy,
                listOf(usStock.copy(geographyKnownAtEpochMillis = valuationAt + 1)),
                valuationAt
            )
        }
    }

    @Test
    fun cashAndMetalsRequireTheirOwnExplicitReference() {
        val cash = exposure("cash", "cash-eur", AssetClass.CASH, "EURO_AREA", "EUR", "50")
        val metal = exposure("metal", "gold", AssetClass.COMMODITY, "GLOBAL", "EUR", "50",
            classification("gold", AssetClass.COMMODITY))
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy.copy(references = policy.references.filterNot { it.id == "euro-cash" }),
                listOf(cash), valuationAt
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy.copy(references = policy.references.filterNot { it.id == "gold" }),
                listOf(metal), valuationAt
            )
        }
    }

    @Test
    fun rejectsAmbiguousPolicyAndInvalidExposureValues() {
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy.copy(references = policy.references + policy.references.first()),
                listOf(exposure("cash", "cash-eur", AssetClass.CASH, "EURO_AREA", "EUR", "1")),
                valuationAt
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy,
                listOf(exposure("cash", "cash-eur", AssetClass.CASH, "EURO_AREA", "EUR", "-1")),
                valuationAt
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy,
                listOf(exposure("cash", "cash-eur", AssetClass.CASH, "EURO_AREA", "EUR", "0")),
                valuationAt
            )
        }
    }

    @Test
    fun allocationsAreDeterministicAndWeightsSumExactlyToOne() {
        val result = BenchmarkSelectionPolicySelector.select(
            policy,
            listOf(
                exposure("a", "a", AssetClass.EQUITY, "US", "USD", "1",
                    classification("a")),
                exposure("b", "b", AssetClass.EQUITY, "EUROPE", "EUR", "1",
                    classification("b")),
                exposure("c", "c", AssetClass.COMMODITY, "GLOBAL", "EUR", "1",
                    classification("c", AssetClass.COMMODITY))
            ),
            valuationAt
        )
        val sum = result.definition.components.fold(BigDecimal.ZERO) { total, component ->
            total.add(component.weight)
        }
        assertEquals(0, sum.compareTo(BigDecimal.ONE))
        assertEquals(result.definition.components.map { it.componentId }.sorted(),
            result.definition.components.map { it.componentId })
    }

    @Test
    fun compositionFingerprintChangesWhenWeightsOrPolicyVersionChanges() {
        val original = listOf(
            exposure("a", "a", AssetClass.EQUITY, "US", "USD", "60", classification("a")),
            exposure("b", "b", AssetClass.EQUITY, "EUROPE", "EUR", "40", classification("b"))
        )
        val first = BenchmarkSelectionPolicySelector.select(policy, original, valuationAt)
        val changedHoldings = BenchmarkSelectionPolicySelector.select(
            policy,
            original.map { if (it.exposureId == "a") it.copy(marketValueBase = d("61")) else it },
            valuationAt
        )
        val changedPolicy = BenchmarkSelectionPolicySelector.select(
            policy.copy(version = "4"), original, valuationAt
        )

        assertEquals(false, first.compositionFingerprint == changedHoldings.compositionFingerprint)
        assertEquals(false, first.definition.version == changedHoldings.definition.version)
        assertEquals(false, first.definition.version == changedPolicy.definition.version)
        assertEquals(true, first.compositionFingerprint.matches(Regex("[a-f0-9]{64}")))
    }

    @Test
    fun rejectsMismatchedClassificationAssetClassAndUnsupportedTaxonomy() {
        val base = exposure("stock", "stock", AssetClass.EQUITY, "US", "USD", "100",
            classification("stock", AssetClass.COMMODITY))
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(policy, listOf(base), valuationAt)
        }
        val unsupported = classification("stock").copy(taxonomyVersion = "future-taxonomy")
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkSelectionPolicySelector.select(
                policy, listOf(base.copy(classification = unsupported)), valuationAt
            )
        }
    }
}
