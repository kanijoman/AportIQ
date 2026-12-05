package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortfolioDatabaseDeviceTest {
    @Test
    fun persistsLedgerAcrossReopenAndKeepsInsertionOrderForEqualTimestamps() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "aportiq-device-${UUID.randomUUID()}.db"
        context.deleteDatabase(databaseName)

        val builder = Room.databaseBuilder(context, PortfolioDatabase::class.java, databaseName)
        var database = builder.build()
        try {
            val dao = database.portfolioDao()
            val portfolioId = UUID.randomUUID().toString()
            val instrumentId = UUID.randomUUID().toString()
            dao.insertPortfolio(PortfolioEntity(portfolioId, "Persistencia", "EUR", 1))
            dao.insertInstrument(InstrumentEntity(instrumentId, "ABC", "ABC", "EUR", "EQUITY"))
            val manualAccountId = dao.ensureManualBrokerAccount(portfolioId)

            dao.appendValidatedLedgerEvent(
                LedgerEventEntity(
                    id = "deposit-first",
                    portfolioId = portfolioId,
                    instrumentId = null,
                    type = "DEPOSIT",
                    currency = "EUR",
                    quantity = "0",
                    unitPrice = "0",
                    fee = "0",
                    cashAmount = "100",
                    occurredAtEpochMillis = 100
                )
            )
            dao.appendValidatedLedgerEvent(
                LedgerEventEntity(
                    id = "buy-second",
                    portfolioId = portfolioId,
                    instrumentId = instrumentId,
                    type = "BUY",
                    currency = "EUR",
                    quantity = "2",
                    unitPrice = "10",
                    fee = "1",
                    cashAmount = "-21",
                    occurredAtEpochMillis = 100,
                    accountAttribution = "PORTFOLIO"
                )
            )
            dao.appendValidatedLedgerEvent(
                LedgerEventEntity(
                    id = "buy-second",
                    portfolioId = portfolioId,
                    instrumentId = instrumentId,
                    type = "BUY",
                    currency = "EUR",
                    quantity = "2",
                    unitPrice = "10",
                    fee = "1",
                    cashAmount = "-21",
                    occurredAtEpochMillis = 100,
                    brokerAccountId = manualAccountId,
                    accountAttribution = "ACCOUNT"
                )
            )
            database.close()

            database = builder.build()
            val reopenedDao = database.portfolioDao()
            val persisted = reopenedDao.getLedgerEvents(portfolioId)

            assertEquals(listOf("deposit-first", "buy-second"), persisted.map { it.id })
            assertEquals("Persistencia", reopenedDao.getPortfolio(portfolioId)?.name)
            assertEquals("ABC", reopenedDao.getInstrument(instrumentId)?.symbol)

            val snapshot = LedgerProjector.project(
                persisted.map { row ->
                    LedgerEvent(
                        type = LedgerType.valueOf(row.type),
                        currency = row.currency,
                        cashAmount = BigDecimal(row.cashAmount),
                        instrumentId = row.instrumentId,
                        quantity = BigDecimal(row.quantity),
                        unitPrice = BigDecimal(row.unitPrice),
                        fee = BigDecimal(row.fee),
                        occurredAtEpochMillis = row.occurredAtEpochMillis,
                        id = row.id,
                        reversesEventId = row.reversesEventId,
                        brokerAccountId = row.brokerAccountId,
                        accountAttribution = com.aportiq.core.domain.AccountAttribution.valueOf(row.accountAttribution),
                        transferId = row.transferId,
                        reversesTransferId = row.reversesTransferId
                    )
                }
            )
            assertEquals(0, snapshot.cashByCurrency.getValue("EUR").compareTo(BigDecimal("79")))
            assertEquals(0, snapshot.positions.getValue(instrumentId).quantity.compareTo(BigDecimal("2")))
        } finally {
            database.close()
            context.deleteDatabase(databaseName)
        }
    }
}
