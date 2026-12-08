package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestPointInTimeUniverseTest {
    private fun d(value: String) = BigDecimal(value)
    private fun manifest(
        basis: BacktestUniverseBasis = BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP
    ) = BacktestDatasetManifest(
        datasetId = "pit-universe",
        version = "1",
        providerId = "provider",
        universeVersion = "index-history-v1",
        capturedAtEpochMillis = 5_000L,
        priceBasis = BacktestPriceBasis.RAW_OPEN,
        contentFingerprint = "placeholder",
        universeBasis = basis,
        universeCoverageStartAtEpochMillis = if (basis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP) 1_000L else null,
        universeCoverageEndExclusiveEpochMillis = if (basis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP) 5_000L else null
    )
    private fun bars() = listOf(
        BacktestPriceBar("asset", "listing", "EUR", 2_000L, 2_000L, d("100"), d("100")),
        BacktestPriceBar("asset", "listing", "EUR", 3_000L, 3_000L, d("110"), d("100"))
    )
    private fun membership(
        from: Long = 1_000L,
        until: Long? = 5_000L,
        available: Long = 900L
    ) = BacktestUniverseMembership("membership-1", "asset", "listing", from, until, available)
    private fun request(
        intents: List<BacktestTradeIntent>,
        requirePit: Boolean = true
    ) = BacktestRunRequest(
        runId = "pit-run",
        baseCurrency = "EUR",
        startAtEpochMillis = 1_000L,
        endAtEpochMillis = 4_000L,
        initialCash = d("1000"),
        intents = intents,
        fxRates = emptyList(),
        costs = BacktestCostModel(d("0"), d("0"), d("0"), d("0")),
        maxValuationPriceAgeMillis = 2_000L,
        maxValuationFxAgeMillis = 2_000L,
        requirePointInTimeUniverse = requirePit
    )
    private fun intent(id: String = "buy", generatedAt: Long = 1_500L) =
        BacktestTradeIntent(id, "signal-$id", "asset", "listing", BacktestSide.BUY, d("1"), generatedAt)

    @Test
    fun acceptsTradeOnlyWhenMembershipWasKnownAndActiveAtSignalAndFillTimes() {
        val dataset = BacktestDataset(manifest(), bars(), universeMembership = listOf(membership()))
        val result = BacktestExecutionEngine.run(dataset, request(listOf(intent())))
        assertEquals(1, result.fills.size)
        assertFalse(result.survivorshipBiasRisk)
        assertEquals(BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP, result.universeBasis)
    }

    @Test
    fun rejectsSignalsGeneratedBeforeMembershipWasAvailableOrOutsideItsValidityWindow() {
        val unavailable = BacktestDataset(
            manifest(), bars(), universeMembership = listOf(membership(available = 1_600L))
        )
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(unavailable, request(listOf(intent(generatedAt = 1_500L))))
        }

        val notYetMember = BacktestDataset(
            manifest(), bars(), universeMembership = listOf(membership(from = 2_500L, available = 2_400L))
        )
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(notYetMember, request(listOf(intent(generatedAt = 1_500L))))
        }
    }

    @Test
    fun rejectsPointInTimeRunsWhenUniverseHistoryDoesNotCoverTheWholeRequest() {
        val incomplete = BacktestDatasetManifest(
            datasetId = "pit-universe", version = "1", providerId = "provider",
            universeVersion = "index-history-v1", capturedAtEpochMillis = 5_000L,
            priceBasis = BacktestPriceBasis.RAW_OPEN, contentFingerprint = "placeholder",
            universeBasis = BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP,
            universeCoverageStartAtEpochMillis = 1_500L,
            universeCoverageEndExclusiveEpochMillis = 4_500L
        )
        val dataset = BacktestDataset(incomplete, bars(), universeMembership = listOf(membership()))
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(dataset, request(listOf(intent())))
        }
    }

    @Test
    fun marksLegacyStaticUniverseAsSurvivorshipRiskAndAllowsExplicitStrictOptInOnlyWithHistory() {
        val legacy = BacktestDataset(manifest(BacktestUniverseBasis.STATIC_UNVERIFIED), bars())
        val result = BacktestExecutionEngine.run(legacy, request(listOf(intent()), requirePit = false))
        assertTrue(result.survivorshipBiasRisk)
        assertEquals(BacktestUniverseBasis.STATIC_UNVERIFIED, result.universeBasis)
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(legacy, request(listOf(intent()), requirePit = true))
        }
    }

    @Test
    fun rejectsBarOutsidePointInTimeUniverseMembershipAndOverlappingMembershipPeriods() {
        val outside = BacktestDataset(
            manifest(), bars(),
            universeMembership = listOf(membership(from = 2_500L, available = 2_400L))
        )
        assertThrows(IllegalArgumentException::class.java) {
            BacktestExecutionEngine.run(outside, request(listOf(intent(generatedAt = 1_500L))))
        }

        val overlapping = BacktestDataset(
            manifest(), bars(),
            universeMembership = listOf(
                membership("1".toLong(), 3_000L, 900L),
                BacktestUniverseMembership("membership-2", "asset", "listing", 2_500L, 4_000L, 2_400L)
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            BacktestDatasetIntegrity.canonicalContent(overlapping)
        }
    }

    @Test
    fun membershipHistoryIsCanonicalAndChangesTheDatasetFingerprint() {
        val first = BacktestDataset(manifest(), bars(), universeMembership = listOf(membership()))
        val reordered = first.copy(universeMembership = first.universeMembership.reversed())
        assertEquals(BacktestDatasetIntegrity.fingerprint(first), BacktestDatasetIntegrity.fingerprint(reordered))
        val changed = first.copy(universeMembership = listOf(membership(until = 4_500L)))
        org.junit.Assert.assertNotEquals(
            BacktestDatasetIntegrity.fingerprint(first),
            BacktestDatasetIntegrity.fingerprint(changed)
        )
    }
}
