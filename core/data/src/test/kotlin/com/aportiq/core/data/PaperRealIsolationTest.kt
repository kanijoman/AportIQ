package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #202: paper and real books never mix: paper only on PAPER accounts, and PAPER events stay out of real reports. */
@RunWith(RobolectricTestRunner::class)
class PaperRealIsolationTest {
    private lateinit var db: PortfolioDatabase
    private lateinit var portfolios: PortfolioRepository
    private lateinit var paper: PaperTradingRepository
    private lateinit var portfolioId: String

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        portfolios = PortfolioRepository(db.portfolioDao())
        portfolios.createPortfolio("Cartera", "EUR")
        portfolioId = portfolios.observePortfolios().first().single().id
        db.portfolioDao().insertInstrument(InstrumentEntity("instrument-1", "ABC", "ABC", "EUR", "EQUITY"))
        db.portfolioDao().insertListing(
            ListingEntity("listing-1", "instrument-1", "XPAR", "ABC", "EUR", "Europe/Paris", "XPAR", "ACTIVE")
        )
        paper = PaperTradingRepository(db.portfolioDao(), db.preTradeDecisionDao(), db.transactionRunner())
    }

    @After fun tearDown() { db.close() }

    private fun deposit(id: String, accountId: String, amount: String) = LedgerEventEntity(
        id, portfolioId, null, "DEPOSIT", "EUR", "0", "0", "0", amount, 1,
        brokerAccountId = accountId, accountAttribution = "ACCOUNT"
    )

    @Test
    fun accountsAreRealUnlessCreatedAsPaper() = runBlocking {
        val real = portfolios.createManualBrokerAccount(portfolioId, "Broker")
        val simulated = portfolios.createManualBrokerAccount(portfolioId, "Simulada", BrokerAccountMode.PAPER)

        assertEquals(BrokerAccountMode.REAL, real.mode)
        assertEquals(BrokerAccountMode.PAPER, simulated.mode)
        assertEquals(
            mapOf(real.id to BrokerAccountMode.REAL, simulated.id to BrokerAccountMode.PAPER),
            portfolios.brokerAccounts(portfolioId).associate { it.id to it.mode }
        )
    }

    @Test
    fun paperEventsStayOutOfTheRealLedger() = runBlocking {
        val real = portfolios.createManualBrokerAccount(portfolioId, "Broker")
        val simulated = portfolios.createManualBrokerAccount(portfolioId, "Simulada", BrokerAccountMode.PAPER)
        portfolios.appendEvent(deposit("real-deposit", real.id, "1000"))
        portfolios.appendEvent(deposit("paper-deposit", simulated.id, "5000"))

        assertEquals(listOf("real-deposit"), portfolios.ledgerEvents(portfolioId).map { it.id })
        assertEquals(
            setOf("real-deposit", "paper-deposit"),
            portfolios.ledgerEventsWithPaper(portfolioId).map { it.id }.toSet()
        )
        assertEquals(
            listOf("paper-deposit"),
            portfolios.ledgerEventsForAccount(portfolioId, simulated.id).map { it.id }
        )
    }

    @Test
    fun portfolioLevelEventsStayInTheRealLedger() = runBlocking {
        portfolios.appendEvent(
            LedgerEventEntity(
                "portfolio-cash", portfolioId, null, "DEPOSIT", "EUR", "0", "0", "0", "10", 1,
                accountAttribution = "PORTFOLIO"
            )
        )

        assertEquals(listOf("portfolio-cash"), portfolios.ledgerEvents(portfolioId).map { it.id })
    }

    @Test
    fun proposalsCannotBeCreatedOnARealAccount() = runBlocking {
        val real = portfolios.createManualBrokerAccount(portfolioId, "Broker")

        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { paper.proposeOrder(portfolioId, real.id, "instrument-1", "listing-1", "request", 10L) }
        }

        assertTrue(failure.message.orEmpty().contains("PAPER"))
    }

    @Test
    fun proposalsAreAcceptedOnAPaperAccount() = runBlocking {
        val simulated = portfolios.createManualBrokerAccount(portfolioId, "Simulada", BrokerAccountMode.PAPER)

        val proposal = paper.proposeOrder(portfolioId, simulated.id, "instrument-1", "listing-1", "request", 10L)

        assertEquals(simulated.id, proposal.brokerAccountId)
    }

    @Test
    fun migrationMarksAccountsWithPaperStateOrOrdersAsPaperAndTheRestAsReal() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ApplicationProvider.getApplicationContext())
                .name("migration-14-${UUID.randomUUID()}.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(13) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE broker_accounts (id TEXT NOT NULL PRIMARY KEY, " +
                                "provider TEXT NOT NULL, displayName TEXT NOT NULL)"
                        )
                        db.execSQL("CREATE TABLE paper_trading_state (accountId TEXT NOT NULL PRIMARY KEY)")
                        listOf("paper_order_proposals", "paper_order_records").forEach {
                            db.execSQL("CREATE TABLE $it (id TEXT NOT NULL PRIMARY KEY, brokerAccountId TEXT NOT NULL)")
                        }
                        listOf("real", "with-state", "with-proposal", "with-order").forEach {
                            db.execSQL("INSERT INTO broker_accounts VALUES('$it', 'MANUAL', '$it')")
                        }
                        db.execSQL("INSERT INTO paper_trading_state VALUES('with-state')")
                        db.execSQL("INSERT INTO paper_order_proposals VALUES('p1', 'with-proposal')")
                        db.execSQL("INSERT INTO paper_order_records VALUES('o1', 'with-order')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqlite = helper.writableDatabase

        MIGRATION_13_14.migrate(sqlite)

        val modes = buildMap {
            sqlite.query("SELECT id, mode FROM broker_accounts").use {
                while (it.moveToNext()) put(it.getString(0), it.getString(1))
            }
        }
        assertEquals(
            mapOf(
                "real" to "REAL", "with-state" to "PAPER", "with-proposal" to "REAL", "with-order" to "PAPER"
            ),
            modes
        )
        sqlite.close()
    }
}
