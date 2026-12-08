package com.aportiq.core.data

import android.content.Context
import com.aportiq.core.domain.CashExposureValue
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import com.aportiq.core.domain.PortfolioPerformanceSnapshot
import com.aportiq.core.domain.PositionExposureValue
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import java.math.BigDecimal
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
        val recovered = history.first().toCompleteDomain().performance
        assertEquals(BigDecimal("80"), recovered.marketValueBase)
        assertEquals("listing-1", recovered.marketDataUsed.single().listingId)
        assertEquals(BigDecimal("100"), recovered.marketDataUsed.single().price)
        assertEquals("instrument-1", recovered.positionExposuresBase.single().instrumentId)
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
    fun rejectsSnapshotWhosePersistedPositionBreakdownDoesNotReconcile() = runBlocking {
        portfolios.insertPortfolio(PortfolioEntity("p1", "Portfolio", "EUR", 1L))
        val valid = snapshot("p1", "2026-12-08", 1_796_702_400_000L)
        val incompletePerformance = valid.toCompleteDomain().performance.copy(
            positionExposuresBase = emptyList(),
            marketDataUsed = emptyList()
        )
        try {
            snapshots.saveCompleteSnapshot(
                valid.copy(performancePayload = PortfolioPerformanceSnapshotCodec.encode(incompletePerformance))
            )
            fail("Expected incomplete position breakdown rejection")
        } catch (_: IllegalArgumentException) {
            assertNull(snapshots.getForDate("p1", "2026-12-08"))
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
        maxDataAgeMillis = 604_800_000L,
        performancePayload = PortfolioPerformanceSnapshotCodec.encode(PortfolioPerformanceSnapshot(
            baseCurrency = "EUR",
            valuationAtEpochMillis = valuationAt,
            fxSelectionPolicyVersion = "fx-selection-v1",
            cashValueBase = BigDecimal("40"),
            marketValueBase = BigDecimal("80"),
            totalEquityBase = BigDecimal("120"),
            openCostBasisBase = BigDecimal("70"),
            realizedPnlBase = BigDecimal("0"),
            unrealizedPnlBase = BigDecimal("10"),
            feesBase = BigDecimal("0"),
            externalFlowsBase = BigDecimal("15"),
            marketDataUsed = listOf(MarketPriceObservation(
                instrumentId = "instrument-1", listingId = "listing-1", currency = "EUR",
                price = BigDecimal("100"), observedAtEpochMillis = valuationAt - 60_000L,
                receivedAtEpochMillis = valuationAt - 30_000L, source = "EODHD", basis = MarketPriceBasis.RAW
            )),
            fxDataUsed = emptyList(),
            positionExposuresBase = listOf(PositionExposureValue("instrument-1", "listing-1", "EUR", BigDecimal("80"))),
            cashExposuresBase = listOf(CashExposureValue("EUR", BigDecimal("40")))
        ))
    )
}
