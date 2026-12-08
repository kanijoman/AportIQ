package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioValuationSnapshotPersistenceTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var snapshots: PortfolioValuationSnapshotDao
    private lateinit var portfolios: PortfolioDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, PortfolioDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        snapshots = database.portfolioValuationSnapshotDao()
        portfolios = database.portfolioDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun persistsCompleteSnapshotAndReturnsHistoryInDateOrder() = runBlocking {
        portfolios.insertPortfolio(PortfolioEntity("p1", "Portfolio", "EUR", 1L))
        snapshots.saveCompleteSnapshot(snapshot("p1", "2026-12-09", 1_796_788_800_000L))
        snapshots.saveCompleteSnapshot(snapshot("p1", "2026-12-08", 1_796_702_400_000L))

        val history = snapshots.getHistory("p1")
        assertEquals(listOf("2026-12-08", "2026-12-09"), history.map { it.valuationDateUtc })
        assertEquals("120", history.first().totalEquityBase)
        assertNotNull(snapshots.getForDate("p1", "2026-12-08"))
    }

    @Test
    fun samePortfolioAndUtcDateCannotBeOverwritten() = runBlocking {
        portfolios.insertPortfolio(PortfolioEntity("p1", "Portfolio", "EUR", 1L))
        snapshots.saveCompleteSnapshot(snapshot("p1", "2026-12-08", 1_796_702_400_000L))
        try {
            snapshots.saveCompleteSnapshot(snapshot("p1", "2026-12-08", 1_796_702_400_000L, id = "replacement"))
            fail("Expected unique portfolio/day constraint")
        } catch (_: Exception) {
            assertEquals(1, snapshots.getHistory("p1").size)
        }
    }

    @Test
    fun rejectsUnknownPortfolioAndDoesNotPersistSnapshot() = runBlocking {
        try {
            snapshots.saveCompleteSnapshot(snapshot("missing", "2026-12-08", 1_796_702_400_000L))
            fail("Expected unknown portfolio rejection")
        } catch (_: IllegalArgumentException) {
            assertEquals(emptyList<PortfolioValuationSnapshotEntity>(), snapshots.getHistory("missing"))
        }
    }

    @Test
    fun rejectsInvalidSnapshotBeforeWritingAnyRow() = runBlocking {
        portfolios.insertPortfolio(PortfolioEntity("p1", "Portfolio", "EUR", 1L))
        try {
            snapshots.saveCompleteSnapshot(snapshot("p1", "2026-12-08", 1_796_702_400_000L, equity = "121"))
            fail("Expected reconciliation rejection")
        } catch (_: IllegalArgumentException) {
            assertNull(snapshots.getForDate("p1", "2026-12-08"))
        }
    }

    private fun snapshot(
        portfolioId: String,
        date: String,
        valuationAt: Long,
        id: String = UUID.randomUUID().toString(),
        equity: String = "120"
    ) = PortfolioValuationSnapshotEntity(
        id = id,
        portfolioId = portfolioId,
        valuationDateUtc = date,
        valuationAtEpochMillis = valuationAt,
        capturedAtEpochMillis = valuationAt,
        baseCurrency = "EUR",
        totalEquityBase = equity,
        marketValueBase = "80",
        cashValueBase = "40",
        externalFlowsBase = "15",
        fxSelectionPolicyVersion = "fx-selection-v1",
        provenanceDigest = "a".repeat(64),
        maxDataAgeMillis = 604_800_000L
    )
}
