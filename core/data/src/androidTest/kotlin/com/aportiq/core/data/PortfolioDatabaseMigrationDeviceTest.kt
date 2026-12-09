package com.aportiq.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aportiq.core.domain.LedgerProjector
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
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
            .addMigrations(*PORTFOLIO_DATABASE_MIGRATIONS)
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
            assertEquals(PORTFOLIO_DATABASE_MIGRATIONS.last().endVersion, migrated.openHelper.writableDatabase.version)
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
