package com.aportiq.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import com.aportiq.core.domain.LedgerProjector
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
class PortfolioDatabaseMigrationDeviceTest {
    @Test
    fun migratesV1RowsAsLegacyWithoutChangingLedgerValues() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-migration-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val portfolioId = "legacy-portfolio"
        val eventId = "legacy-deposit"

        val old = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        try {
            old.execSQL("CREATE TABLE portfolios (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, baseCurrency TEXT NOT NULL, createdAtEpochMillis INTEGER NOT NULL)")
            old.execSQL("CREATE TABLE broker_accounts (id TEXT NOT NULL PRIMARY KEY, provider TEXT NOT NULL, displayName TEXT NOT NULL)")
            old.execSQL("CREATE TABLE portfolio_broker_accounts (portfolioId TEXT NOT NULL, brokerAccountId TEXT NOT NULL, PRIMARY KEY(portfolioId, brokerAccountId), FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(brokerAccountId) REFERENCES broker_accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
            old.execSQL("CREATE TABLE instruments (id TEXT NOT NULL PRIMARY KEY, symbol TEXT NOT NULL, name TEXT NOT NULL, currency TEXT NOT NULL, assetType TEXT NOT NULL)")
            old.execSQL("CREATE TABLE ledger_events (id TEXT NOT NULL PRIMARY KEY, portfolioId TEXT NOT NULL, instrumentId TEXT, type TEXT NOT NULL, currency TEXT NOT NULL, quantity TEXT NOT NULL, unitPrice TEXT NOT NULL, fee TEXT NOT NULL, cashAmount TEXT NOT NULL, occurredAtEpochMillis INTEGER NOT NULL, reversesEventId TEXT, FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE RESTRICT, FOREIGN KEY(instrumentId) REFERENCES instruments(id) ON UPDATE NO ACTION ON DELETE RESTRICT)")
            old.execSQL("CREATE INDEX index_portfolios_name ON portfolios(name)")
            old.execSQL("CREATE INDEX index_broker_accounts_provider ON broker_accounts(provider)")
            old.execSQL("CREATE INDEX index_portfolio_broker_accounts_brokerAccountId ON portfolio_broker_accounts(brokerAccountId)")
            old.execSQL("CREATE INDEX index_instruments_symbol ON instruments(symbol)")
            old.execSQL("CREATE INDEX index_ledger_events_portfolioId ON ledger_events(portfolioId)")
            old.execSQL("CREATE INDEX index_ledger_events_instrumentId ON ledger_events(instrumentId)")
            old.execSQL("CREATE INDEX index_ledger_events_portfolioId_occurredAtEpochMillis ON ledger_events(portfolioId, occurredAtEpochMillis)")
            old.execSQL("INSERT INTO portfolios VALUES('$portfolioId', 'Legacy', 'EUR', 10)")
            old.execSQL("INSERT INTO instruments VALUES('legacy-instrument', 'LEGACY', 'Legacy Instrument', 'EUR', 'EQUITY')")
            old.execSQL("INSERT INTO ledger_events VALUES('$eventId', '$portfolioId', NULL, 'DEPOSIT', 'EUR', '0', '0', '0', '125.50', 20, NULL)")
            old.execSQL("INSERT INTO ledger_events VALUES('legacy-buy', '$portfolioId', 'legacy-instrument', 'BUY', 'EUR', '2', '10.25', '0.50', '-21.00', 30, NULL)")
            old.version = 1
        } finally {
            old.close()
        }

        val migrated = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
            .build()
        try {
            val dao = migrated.portfolioDao()
            val rows = dao.getLedgerEvents(portfolioId)
            assertEquals(2, rows.size)
            val deposit = rows.single { it.id == eventId }
            assertEquals("DEPOSIT", deposit.type)
            assertEquals("125.50", deposit.cashAmount)
            assertEquals("LEGACY_UNATTRIBUTED", deposit.accountAttribution)
            assertNull(deposit.brokerAccountId)
            assertNull(deposit.transferId)

            val buy = rows.single { it.id == "legacy-buy" }
            assertEquals("BUY", buy.type)
            assertEquals("legacy-instrument", buy.instrumentId)
            assertNull(buy.listingId)
            assertEquals("EUR", buy.currency)
            assertEquals("2", buy.quantity)
            assertEquals("10.25", buy.unitPrice)
            assertEquals("0.50", buy.fee)
            assertEquals("-21.00", buy.cashAmount)
            assertEquals(30L, buy.occurredAtEpochMillis)
            assertEquals("LEGACY_UNATTRIBUTED", buy.accountAttribution)
            assertNull(buy.brokerAccountId)
            assertNull(buy.transferId)
            assertEquals("Legacy", dao.getPortfolio(portfolioId)?.name)
            val projection = LedgerProjector.projectDetailed(rows.map { it.toDomainEventForTest() })
            assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(java.math.BigDecimal("104.50")))
            assertEquals(0, projection.cashByCurrencyLegacyUnattributed.getValue("EUR").compareTo(java.math.BigDecimal("104.50")))
            val legacyPosition = projection.consolidated.positions.getValue("legacy-instrument")
            assertEquals(0, legacyPosition.quantity.compareTo(java.math.BigDecimal("2")))
            assertEquals(0, legacyPosition.averageCost.compareTo(java.math.BigDecimal("10.50")))
            assertEquals(emptyList<ListingEntity>(), dao.getListingsForInstrument("legacy-instrument"))
            assertEquals(7, migrated.openHelper.writableDatabase.version)
            assertEquals(1L, migrated.openHelper.writableDatabase.compileStatement("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'portfolio_valuation_snapshots'").simpleQueryForLong())
            migrated.openHelper.writableDatabase.query("PRAGMA table_info(paper_order_proposals)").use { cursor ->
                val columns = buildList {
                    while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                }
                assertTrue(columns.contains("approvedQuotePayload"))
            }
            migrated.openHelper.writableDatabase.query("PRAGMA table_info(portfolio_valuation_snapshots)").use { cursor ->
                val columns = buildList {
                    while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                }
                assertTrue(columns.contains("performancePayload"))
            }
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }


    @Test
    fun migratesV2ThroughV5PreservingLedgerAndAddingListingClassificationAndSnapshotSchema() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-migration-v2-v3-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val old = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        try {
            old.execSQL("CREATE TABLE portfolios (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, baseCurrency TEXT NOT NULL, createdAtEpochMillis INTEGER NOT NULL)")
            old.execSQL("CREATE TABLE broker_accounts (id TEXT NOT NULL PRIMARY KEY, provider TEXT NOT NULL, displayName TEXT NOT NULL)")
            old.execSQL("CREATE TABLE portfolio_broker_accounts (portfolioId TEXT NOT NULL, brokerAccountId TEXT NOT NULL, PRIMARY KEY(portfolioId, brokerAccountId), FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(brokerAccountId) REFERENCES broker_accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
            old.execSQL("CREATE TABLE instruments (id TEXT NOT NULL PRIMARY KEY, symbol TEXT NOT NULL, name TEXT NOT NULL, currency TEXT NOT NULL, assetType TEXT NOT NULL)")
            old.execSQL("""
                CREATE TABLE ledger_events (
                    id TEXT NOT NULL PRIMARY KEY, portfolioId TEXT NOT NULL, instrumentId TEXT,
                    type TEXT NOT NULL, currency TEXT NOT NULL, quantity TEXT NOT NULL,
                    unitPrice TEXT NOT NULL, fee TEXT NOT NULL, cashAmount TEXT NOT NULL,
                    occurredAtEpochMillis INTEGER NOT NULL, reversesEventId TEXT,
                    brokerAccountId TEXT, accountAttribution TEXT NOT NULL, transferId TEXT,
                    reversesTransferId TEXT,
                    FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE RESTRICT,
                    FOREIGN KEY(instrumentId) REFERENCES instruments(id) ON UPDATE NO ACTION ON DELETE RESTRICT,
                    FOREIGN KEY(portfolioId, brokerAccountId) REFERENCES portfolio_broker_accounts(portfolioId, brokerAccountId) ON UPDATE NO ACTION ON DELETE RESTRICT
                )
            """.trimIndent())
            old.execSQL("CREATE INDEX index_portfolios_name ON portfolios(name)")
            old.execSQL("CREATE INDEX index_broker_accounts_provider ON broker_accounts(provider)")
            old.execSQL("CREATE INDEX index_portfolio_broker_accounts_brokerAccountId ON portfolio_broker_accounts(brokerAccountId)")
            old.execSQL("CREATE INDEX index_instruments_symbol ON instruments(symbol)")
            old.execSQL("CREATE INDEX index_ledger_events_portfolioId ON ledger_events(portfolioId)")
            old.execSQL("CREATE INDEX index_ledger_events_instrumentId ON ledger_events(instrumentId)")
            old.execSQL("CREATE INDEX index_ledger_events_portfolioId_occurredAtEpochMillis ON ledger_events(portfolioId, occurredAtEpochMillis)")
            old.execSQL("CREATE INDEX index_ledger_events_portfolioId_brokerAccountId_occurredAtEpochMillis ON ledger_events(portfolioId, brokerAccountId, occurredAtEpochMillis)")
            old.execSQL("CREATE INDEX index_ledger_events_transferId ON ledger_events(transferId)")
            old.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            old.execSQL("INSERT INTO room_master_table (id, identity_hash) VALUES (42, '48f159eae391b1dd48ec90b45d875455')")

            old.execSQL("INSERT INTO portfolios VALUES('portfolio-v2', 'V2 portfolio', 'EUR', 100)")
            old.execSQL("INSERT INTO broker_accounts VALUES('broker-v2', 'TEST', 'V2 broker')")
            old.execSQL("INSERT INTO portfolio_broker_accounts VALUES('portfolio-v2', 'broker-v2')")
            old.execSQL("INSERT INTO instruments VALUES('instrument-v2', 'V2', 'Version Two Instrument', 'EUR', 'EQUITY')")
            old.execSQL("""
                INSERT INTO ledger_events VALUES(
                    'event-v2', 'portfolio-v2', 'instrument-v2', 'BUY', 'EUR',
                    '3', '12.50', '0.75', '-38.25', 250, NULL, 'broker-v2',
                    'ACCOUNT', NULL, NULL
                )
            """.trimIndent())
            old.version = 2
        } finally {
            old.close()
        }

        val migrated = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
            .build()
        try {
            val dao = migrated.portfolioDao()
            val rows = dao.getLedgerEvents("portfolio-v2")
            assertEquals(1, rows.size)
            val event = rows.single()
            assertEquals("event-v2", event.id)
            assertEquals("instrument-v2", event.instrumentId)
            assertNull(event.listingId)
            assertEquals("broker-v2", event.brokerAccountId)
            assertEquals("ACCOUNT", event.accountAttribution)
            assertEquals("3", event.quantity)
            assertEquals("12.50", event.unitPrice)
            assertEquals("0.75", event.fee)
            assertEquals("-38.25", event.cashAmount)
            assertEquals(250L, event.occurredAtEpochMillis)
            assertEquals("V2 portfolio", dao.getPortfolio("portfolio-v2")?.name)
            assertEquals(listOf("broker-v2"), dao.getBrokerAccountsForPortfolio("portfolio-v2").map { it.id })
            assertEquals(emptyList<ListingEntity>(), dao.getListingsForInstrument("instrument-v2"))

            val db = migrated.openHelper.writableDatabase
            assertEquals(7, db.version)
            assertEquals(1L, db.compileStatement("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'portfolio_valuation_snapshots'").simpleQueryForLong())
            assertEquals(1L, db.compileStatement("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'paper_trading_state'").simpleQueryForLong())
            assertEquals(1L, db.compileStatement("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'paper_order_proposals'").simpleQueryForLong())
            assertEquals(1L, db.compileStatement("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'paper_order_records'").simpleQueryForLong())
            assertEquals(1L, db.compileStatement("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'paper_execution_records'").simpleQueryForLong())
            db.query("PRAGMA table_info(paper_order_proposals)").use { cursor ->
                val columns = buildList {
                    while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                }
                assertTrue(columns.contains("approvedQuotePayload"))
            }
            db.query("PRAGMA foreign_key_list(ledger_events)").use { cursor ->
                val targets = buildList {
                    while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("table")))
                }
                assertTrue(targets.contains("listings"))
                assertTrue(targets.contains("portfolio_broker_accounts"))
            }
            db.query("PRAGMA index_list(ledger_events)").use { cursor ->
                val indices = buildList {
                    while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                }
                assertTrue(indices.contains("index_ledger_events_listingId"))
                assertTrue(indices.contains("index_ledger_events_portfolioId_brokerAccountId_occurredAtEpochMillis"))
            }
            assertEquals(0, db.compileStatement("SELECT COUNT(*) FROM listings").simpleQueryForLong().toInt())
            assertEquals(0, db.compileStatement("SELECT COUNT(*) FROM provider_instrument_mappings").simpleQueryForLong().toInt())
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }

    private fun LedgerEventEntity.toDomainEventForTest() = com.aportiq.core.domain.LedgerEvent(
        type = com.aportiq.core.domain.LedgerType.valueOf(type),
        currency = currency,
        cashAmount = java.math.BigDecimal(cashAmount),
        instrumentId = instrumentId,
        quantity = java.math.BigDecimal(quantity),
        unitPrice = java.math.BigDecimal(unitPrice),
        fee = java.math.BigDecimal(fee),
        occurredAtEpochMillis = occurredAtEpochMillis,
        id = id,
        reversesEventId = reversesEventId,
        brokerAccountId = brokerAccountId,
        accountAttribution = com.aportiq.core.domain.AccountAttribution.valueOf(accountAttribution),
        transferId = transferId,
        reversesTransferId = reversesTransferId
    )
}
