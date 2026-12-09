package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.BacktestCostModel
import com.aportiq.core.domain.BacktestDataset
import com.aportiq.core.domain.BacktestDatasetIntegrity
import com.aportiq.core.domain.BacktestDatasetManifest
import com.aportiq.core.domain.BacktestPriceBar
import com.aportiq.core.domain.BacktestPriceBasis
import com.aportiq.core.domain.BacktestRunRequest
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BacktestExperimentRunnerTest {
    private lateinit var db: PortfolioDatabase
    private lateinit var runner: BacktestExperimentRunner

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java).allowMainThreadQueries().build()
        runner = BacktestExperimentRunner(db.backtestDatasetDao(), db.backtestExperimentDao())
    }

    @After fun tearDown() = db.close()

    /** #203: the runner re-sealed the dataset and verified it against its own seal, so tampering went unnoticed. */
    @Test fun datasetAlteredAfterSealingIsRejectedAndNothingIsPersisted() {
        val sealed = BacktestDatasetIntegrity.seal(dataset())
        val tampered = sealed.copy(bars = sealed.bars.map { it.copy(openPrice = BigDecimal("11.00")) })

        val failure = assertThrows(IllegalArgumentException::class.java) { runBlocking { run(tampered) } }

        assertTrue(failure.message.orEmpty().contains("fingerprint"))
        assertTrue(runBlocking { db.backtestExperimentDao().listForDataset("daily-us", "v1") }.isEmpty())
        assertEquals(null, runBlocking { db.backtestDatasetDao().get("daily-us", "v1") })
    }

    @Test fun datasetThatWasNeverSealedIsRejected() {
        val failure = assertThrows(IllegalArgumentException::class.java) { runBlocking { run(dataset()) } }
        assertTrue(failure.message.orEmpty().contains("fingerprint"))
    }

    @Test fun sealedDatasetIsPublishedAndTheExperimentIsLinkedToItsFingerprint() = runBlocking {
        val sealed = BacktestDatasetIntegrity.seal(dataset())

        val result = run(sealed)

        assertEquals(sealed.manifest.contentFingerprint, result.datasetFingerprint)
        val published = db.backtestDatasetDao().get("daily-us", "v1")
        assertEquals(sealed.manifest.contentFingerprint, published?.contentFingerprint)
        val experiment = db.backtestExperimentDao().getById("run-1")
        assertEquals(sealed.manifest.contentFingerprint, experiment?.datasetFingerprint)
    }

    private suspend fun run(dataset: BacktestDataset) = runner.runAndPersist(
        dataset, request(), "momentum", "1", "config-v1", 5L
    )

    private fun dataset() = BacktestDataset(
        BacktestDatasetManifest(
            "daily-us", "v1", "provider", "universe-v1", 300L, BacktestPriceBasis.RAW_OPEN, "placeholder"
        ),
        bars = listOf(
            BacktestPriceBar("i1", "l1", "USD", 100L, 100L, BigDecimal("10.00"), BigDecimal("100")),
            BacktestPriceBar("i1", "l1", "USD", 200L, 200L, BigDecimal("10.50"), BigDecimal("100"))
        )
    )

    private fun request() = BacktestRunRequest(
        runId = "run-1", baseCurrency = "USD", startAtEpochMillis = 100L, endAtEpochMillis = 250L,
        initialCash = BigDecimal("1000.00"), intents = emptyList(), fxRates = emptyList(),
        costs = BacktestCostModel(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
        maxValuationPriceAgeMillis = 1_000L, maxValuationFxAgeMillis = 1_000L
    )
}
