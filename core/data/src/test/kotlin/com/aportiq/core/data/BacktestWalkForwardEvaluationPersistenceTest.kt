package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.BacktestDataset
import com.aportiq.core.domain.BacktestDatasetIntegrity
import com.aportiq.core.domain.BacktestDatasetManifest
import com.aportiq.core.domain.BacktestPriceBar
import com.aportiq.core.domain.BacktestPriceBasis
import com.aportiq.core.domain.BacktestRunResult
import com.aportiq.core.domain.BacktestTimeWindow
import com.aportiq.core.domain.BacktestUniverseBasis
import com.aportiq.core.domain.BacktestUniverseMembership
import com.aportiq.core.domain.BacktestWalkForwardEvaluationResult
import com.aportiq.core.domain.BacktestWalkForwardFold
import com.aportiq.core.domain.BacktestWalkForwardFoldResult
import com.aportiq.core.domain.BacktestWalkForwardSummary
import com.aportiq.core.domain.BenchmarkComparisonResult
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BacktestWalkForwardEvaluationPersistenceTest {
    private lateinit var db: PortfolioDatabase
    private lateinit var store: BacktestWalkForwardEvaluationStore

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java).allowMainThreadQueries().build()
        store = BacktestWalkForwardEvaluationStore(db.backtestDatasetDao(), db.backtestWalkForwardEvaluationDao())
    }

    @After fun tearDown() = db.close()

    @Test fun exactReplayIsIdempotentAndReusedIdWithDifferentEvidenceIsRejected() = runBlocking {
        val dataset = publish(pointInTimeDataset())
        assertTrue(append(dataset, "wf-1"))
        assertFalse(append(dataset, "wf-1"))

        val conflict = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { append(dataset, "wf-1", configurationFingerprint = "config-v2") }
        }
        assertTrue(conflict.message.orEmpty().contains("reused"))
        assertEquals(1, db.backtestWalkForwardEvaluationDao().listForDataset("daily-us", "v1").size)
    }

    @Test fun evaluationsAreListedByDatasetAndStrategyInCreationOrder() = runBlocking {
        val dataset = publish(pointInTimeDataset())
        append(dataset, "wf-late", createdAt = 20L)
        append(dataset, "wf-early", createdAt = 10L)

        val dao = db.backtestWalkForwardEvaluationDao()
        assertEquals(listOf("wf-early", "wf-late"), dao.listForDataset("daily-us", "v1").map { it.evaluationId })
        assertEquals(listOf("wf-early", "wf-late"), dao.listForStrategy("momentum", "1").map { it.evaluationId })
    }

    @Test fun rejectsEvaluationWhenDatasetVersionWasNeverPublished() {
        val unpublished = BacktestDatasetIntegrity.seal(pointInTimeDataset())
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { append(unpublished, "wf-1") }
        }
        assertTrue(failure.message.orEmpty().contains("previously persisted"))
    }

    @Test fun rejectsEvaluationWhenPublishedFingerprintDiffersFromEvaluatedDataset() = runBlocking {
        publish(pointInTimeDataset())
        val altered = BacktestDatasetIntegrity.seal(pointInTimeDataset(openPrice = "11.00"))
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { append(altered, "wf-1") }
        }
        assertTrue(failure.message.orEmpty().contains("fingerprint"))
    }

    @Test fun rejectsFoldRunThatDoesNotDeclareAPointInTimeUniverseWithoutSurvivorshipRisk() = runBlocking {
        val dataset = publish(pointInTimeDataset())
        val staticRun = evaluation(dataset.manifest.contentFingerprint, runUniverseBasis = BacktestUniverseBasis.STATIC_UNVERIFIED)
        val riskyRun = evaluation(dataset.manifest.contentFingerprint, runSurvivorshipBiasRisk = true)
        for (evaluation in listOf(staticRun, riskyRun)) {
            val failure = assertThrows(IllegalArgumentException::class.java) {
                runBlocking { store.appendImmutable(dataset, "wf-1", evaluation, "momentum", "1", "config-v1", 5L) }
            }
            assertTrue(failure.message.orEmpty().contains("point-in-time"))
        }
    }

    @Test fun rejectsFoldWindowsOutsideTheDatasetUniverseCoverage() = runBlocking {
        val dataset = publish(pointInTimeDataset())
        val beyondCoverage = evaluation(dataset.manifest.contentFingerprint, testWindow = BacktestTimeWindow(160, 300))
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { store.appendImmutable(dataset, "wf-1", beyondCoverage, "momentum", "1", "config-v1", 5L) }
        }
        assertTrue(failure.message.orEmpty().contains("coverage"))
    }

    private suspend fun publish(dataset: BacktestDataset): BacktestDataset {
        val sealed = BacktestDatasetIntegrity.seal(dataset)
        db.backtestDatasetDao().appendImmutable(BacktestDatasetEntity(
            sealed.manifest.datasetId, sealed.manifest.version, sealed.manifest.contentFingerprint,
            "manifest-v1", BacktestDatasetIntegrity.canonicalContent(sealed), 1L
        ))
        return sealed
    }

    private suspend fun append(
        dataset: BacktestDataset,
        evaluationId: String,
        configurationFingerprint: String = "config-v1",
        createdAt: Long = 5L
    ): Boolean = store.appendImmutable(
        dataset, evaluationId, evaluation(dataset.manifest.contentFingerprint),
        "momentum", "1", configurationFingerprint, createdAt
    )

    private fun pointInTimeDataset(openPrice: String = "10.00") = BacktestDataset(
        BacktestDatasetManifest(
            "daily-us", "v1", "provider", "universe-v1", 300L, BacktestPriceBasis.RAW_OPEN, "placeholder",
            universeBasis = BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP,
            universeCoverageStartAtEpochMillis = 0L,
            universeCoverageEndExclusiveEpochMillis = 250L
        ),
        bars = listOf(BacktestPriceBar("i1", "l1", "USD", 160L, 160L, BigDecimal(openPrice), BigDecimal("100"))),
        universeMembership = listOf(BacktestUniverseMembership("m1", "i1", "l1", 0L, null, 0L))
    )

    private fun evaluation(
        datasetFingerprint: String,
        runUniverseBasis: BacktestUniverseBasis = BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP,
        runSurvivorshipBiasRisk: Boolean = false,
        testWindow: BacktestTimeWindow = BacktestTimeWindow(160, 200)
    ): BacktestWalkForwardEvaluationResult {
        val fold = BacktestWalkForwardFold(0, BacktestTimeWindow(0, 100), BacktestTimeWindow(110, 150), testWindow)
        val run = BacktestRunResult(
            runId = "experiment-fold-0", datasetFingerprint = datasetFingerprint,
            fills = emptyList(), unfilledIntentIds = emptyList(),
            endingCash = BigDecimal("112"), totalCostsBase = BigDecimal.ZERO,
            openPositions = emptyList(), realizedPnlBase = BigDecimal.ZERO,
            endingEquityBase = BigDecimal("112"),
            universeBasis = runUniverseBasis,
            survivorshipBiasRisk = runSurvivorshipBiasRisk
        )
        val comparison = BenchmarkComparisonResult(
            testWindow.startInclusive, testWindow.endExclusive - 1L, BigDecimal("0.12"), BigDecimal("0.08"), BigDecimal("0.04"),
            "global", "benchmark-v2", "USD"
        )
        return BacktestWalkForwardEvaluationResult(
            folds = listOf(BacktestWalkForwardFoldResult(fold, run, comparison)),
            universeBasis = BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP,
            survivorshipBiasRisk = false,
            summary = BacktestWalkForwardSummary(
                BigDecimal("0.12"), BigDecimal("0.12"), BigDecimal("0.08"),
                BigDecimal("0.04"), 0.0, 1, true, 0, 40
            )
        )
    }
}
