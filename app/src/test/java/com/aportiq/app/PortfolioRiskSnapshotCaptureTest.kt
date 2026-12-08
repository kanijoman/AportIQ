package com.aportiq.app

import android.content.Context
import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.data.AssetClassificationEntity
import com.aportiq.core.data.FxObservationDatabase
import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.InstrumentEntity
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.MarketPriceObservationDatabase
import com.aportiq.core.data.MarketPriceObservationRepository
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioEntity
import com.aportiq.core.domain.ASSET_CLASS_TAXONOMY_VERSION
import com.aportiq.core.domain.AssetClass
import com.aportiq.core.domain.ClassificationVerificationMethod
import com.aportiq.core.domain.VerifiedAssetClassification
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class PortfolioRiskSnapshotTestApplication : Application()

@RunWith(RobolectricTestRunner::class)
@Config(application = PortfolioRiskSnapshotTestApplication::class)
class PortfolioRiskSnapshotCaptureTest {
    private val valuationAt = 1_796_702_400_000L
    private lateinit var portfolioDb: PortfolioDatabase
    private lateinit var marketDb: MarketPriceObservationDatabase
    private lateinit var fxDb: FxObservationDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        portfolioDb = Room.inMemoryDatabaseBuilder(context, PortfolioDatabase::class.java)
            .allowMainThreadQueries().build()
        marketDb = Room.inMemoryDatabaseBuilder(context, MarketPriceObservationDatabase::class.java)
            .allowMainThreadQueries().build()
        fxDb = Room.inMemoryDatabaseBuilder(context, FxObservationDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        portfolioDb.close()
        marketDb.close()
        fxDb.close()
    }

    @Test
    fun capturesCompleteCashOnlySnapshotAndDoesNotOverwriteSameUtcDay() = runBlocking {
        val dao = portfolioDb.portfolioDao()
        dao.insertPortfolio(PortfolioEntity("p1", "Portfolio", "EUR", 1L))
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "deposit-1", portfolioId = "p1", instrumentId = null, type = "DEPOSIT",
                currency = "EUR", quantity = "0", unitPrice = "0", fee = "0",
                cashAmount = "100", occurredAtEpochMillis = valuationAt - 1_000L,
                accountAttribution = "PORTFOLIO"
            )
        )
        val capture = capture()
        val first = capture.captureAll()
        val second = capture.captureAll()

        assertEquals(1, first.captured)
        assertEquals(0, first.incomplete)
        assertEquals(1, second.alreadyCaptured)
        val saved = portfolioDb.portfolioValuationSnapshotDao().getHistory("p1").single()
        val complete = saved.toCompleteDomain()
        assertEquals(BigDecimal("100"), complete.performance.totalEquityBase)
        assertEquals(BigDecimal("100"), complete.performance.cashExposuresBase.single().marketValueBase)
        assertTrue(saved.provenanceDigest.matches(Regex("[a-f0-9]{64}")))
    }

    @Test
    fun capturesEachPortfolioWithoutMixingTheirLedgerValues() = runBlocking {
        val dao = portfolioDb.portfolioDao()
        dao.insertPortfolio(PortfolioEntity("p1", "One", "EUR", 1L))
        dao.insertPortfolio(PortfolioEntity("p2", "Two", "EUR", 2L))
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "deposit-p1", portfolioId = "p1", instrumentId = null, type = "DEPOSIT",
                currency = "EUR", quantity = "0", unitPrice = "0", fee = "0",
                cashAmount = "100", occurredAtEpochMillis = valuationAt - 1_000L,
                accountAttribution = "PORTFOLIO"
            )
        )
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "deposit-p2", portfolioId = "p2", instrumentId = null, type = "DEPOSIT",
                currency = "EUR", quantity = "0", unitPrice = "0", fee = "0",
                cashAmount = "250", occurredAtEpochMillis = valuationAt - 1_000L,
                accountAttribution = "PORTFOLIO"
            )
        )

        val result = capture().captureAll()

        assertEquals(2, result.captured)
        val snapshots = portfolioDb.portfolioValuationSnapshotDao()
        assertEquals(BigDecimal("100"), snapshots.getHistory("p1").single().toCompleteDomain().performance.totalEquityBase)
        assertEquals(BigDecimal("250"), snapshots.getHistory("p2").single().toCompleteDomain().performance.totalEquityBase)
    }

    @Test
    fun skipsPositionSnapshotWhenNoClassificationWasVerifiedAtValuationTime() = runBlocking {
        val dao = portfolioDb.portfolioDao()
        dao.insertPortfolio(PortfolioEntity("p1", "Portfolio", "EUR", 1L))
        dao.insertInstrument(InstrumentEntity("asset-1", "A1", "Asset", "EUR", "EQUITY"))
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "deposit-1", portfolioId = "p1", instrumentId = null, type = "DEPOSIT",
                currency = "EUR", quantity = "0", unitPrice = "0", fee = "0",
                cashAmount = "100", occurredAtEpochMillis = valuationAt - 20_000L,
                accountAttribution = "PORTFOLIO"
            )
        )
        dao.insertLedgerEvent(
            LedgerEventEntity(
                id = "buy-1", portfolioId = "p1", instrumentId = "asset-1", type = "BUY",
                currency = "EUR", quantity = "1", unitPrice = "10", fee = "0",
                cashAmount = "-10", occurredAtEpochMillis = valuationAt - 10_000L,
                accountAttribution = "LEGACY_UNATTRIBUTED"
            )
        )
        MarketPriceObservationRepository(marketDb.marketPriceObservationDao()).save(
            listOf(
                MarketPriceObservation(
                    instrumentId = "asset-1",
                    currency = "EUR",
                    price = BigDecimal("10"),
                    observedAtEpochMillis = valuationAt - 5_000L,
                    receivedAtEpochMillis = valuationAt - 1_000L,
                    source = "EODHD",
                    basis = MarketPriceBasis.RAW
                )
            )
        )

        val result = capture().captureAll()

        assertEquals(0, result.captured)
        assertEquals(1, result.incomplete)
        assertTrue(portfolioDb.portfolioValuationSnapshotDao().getHistory("p1").isEmpty())
    }

    @Test
    fun capturesPositionWhenClassificationWasVerifiedAndEffectiveAtValuationTime() = runBlocking {
        val dao = portfolioDb.portfolioDao()
        dao.insertPortfolio(PortfolioEntity("p1", "Portfolio", "EUR", 1L))
        dao.insertInstrument(InstrumentEntity("asset-1", "A1", "Asset", "EUR", "EQUITY"))
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "deposit-1", portfolioId = "p1", instrumentId = null, type = "DEPOSIT",
                currency = "EUR", quantity = "0", unitPrice = "0", fee = "0",
                cashAmount = "100", occurredAtEpochMillis = valuationAt - 20_000L,
                accountAttribution = "PORTFOLIO"
            )
        )
        dao.insertLedgerEvent(
            LedgerEventEntity(
                id = "buy-1", portfolioId = "p1", instrumentId = "asset-1", type = "BUY",
                currency = "EUR", quantity = "1", unitPrice = "10", fee = "0",
                cashAmount = "-10", occurredAtEpochMillis = valuationAt - 10_000L,
                accountAttribution = "LEGACY_UNATTRIBUTED"
            )
        )
        dao.insertVerifiedAssetClassification(
            AssetClassificationEntity.fromDomain(
                "classification-1",
                VerifiedAssetClassification(
                    instrumentId = "asset-1",
                    assetClass = AssetClass.EQUITY,
                    taxonomyVersion = ASSET_CLASS_TAXONOMY_VERSION,
                    sourceId = "USER_CONFIRMATION",
                    verifiedAtEpochMillis = valuationAt - 2_000L,
                    verificationMethod = ClassificationVerificationMethod.USER_CONFIRMED,
                    validFromEpochMillis = valuationAt - 2_000L
                )
            )
        )
        MarketPriceObservationRepository(marketDb.marketPriceObservationDao()).save(
            listOf(
                MarketPriceObservation(
                    instrumentId = "asset-1",
                    currency = "EUR",
                    price = BigDecimal("10"),
                    observedAtEpochMillis = valuationAt - 5_000L,
                    receivedAtEpochMillis = valuationAt - 1_000L,
                    source = "EODHD",
                    basis = MarketPriceBasis.RAW
                )
            )
        )

        val result = capture().captureAll()

        assertEquals(1, result.captured)
        assertEquals(0, result.incomplete)
        assertEquals(1, portfolioDb.portfolioValuationSnapshotDao().getHistory("p1").size)
    }

    @Test
    fun skipsPositionWhenOnlyPriceWasReceivedAfterValuationInstant() = runBlocking {
        val dao = portfolioDb.portfolioDao()
        dao.insertPortfolio(PortfolioEntity("p1", "Portfolio", "EUR", 1L))
        dao.insertInstrument(InstrumentEntity("asset-1", "A1", "Asset", "EUR", "EQUITY"))
        dao.insertLedgerEvent(
            LedgerEventEntity(
                id = "buy-1", portfolioId = "p1", instrumentId = "asset-1", type = "BUY",
                currency = "EUR", quantity = "1", unitPrice = "10", fee = "0",
                cashAmount = "-10", occurredAtEpochMillis = valuationAt - 10_000L,
                accountAttribution = "LEGACY_UNATTRIBUTED"
            )
        )
        MarketPriceObservationRepository(marketDb.marketPriceObservationDao()).save(
            listOf(
                MarketPriceObservation(
                    instrumentId = "asset-1",
                    currency = "EUR",
                    price = BigDecimal("10"),
                    observedAtEpochMillis = valuationAt - 5_000L,
                    receivedAtEpochMillis = valuationAt + 1_000L,
                    source = "EODHD",
                    basis = MarketPriceBasis.RAW
                )
            )
        )

        val result = capture().captureAll()

        assertEquals(0, result.captured)
        assertEquals(1, result.incomplete)
        assertTrue(portfolioDb.portfolioValuationSnapshotDao().getHistory("p1").isEmpty())
    }

    private fun capture() = PortfolioRiskSnapshotCapture(
        portfolios = portfolioDb.portfolioDao(),
        snapshots = portfolioDb.portfolioValuationSnapshotDao(),
        marketPrices = MarketPriceObservationRepository(marketDb.marketPriceObservationDao()),
        fxObservations = FxObservationRepository(fxDb.fxObservationDao()),
        now = { valuationAt }
    )
}
