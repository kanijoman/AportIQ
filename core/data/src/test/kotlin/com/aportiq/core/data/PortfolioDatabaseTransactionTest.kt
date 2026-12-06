package com.aportiq.core.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioDatabaseTransactionTest {
    @Test
    fun transferInsertFailureRollsBackTheAlreadyInsertedOutgoingLeg() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-transfer-rollback-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            val portfolioId = "portfolio"
            dao.insertPortfolio(PortfolioEntity(portfolioId, "Rollback", "EUR", 1))
            dao.createBrokerAccountForPortfolio(
                portfolioId,
                BrokerAccountEntity("account-a", "TEST", "Account A")
            )
            dao.createBrokerAccountForPortfolio(
                portfolioId,
                BrokerAccountEntity("account-b", "TEST", "Account B")
            )
            dao.appendValidatedLedgerEvent(
                LedgerEventEntity(
                    id = "deposit",
                    portfolioId = portfolioId,
                    instrumentId = null,
                    type = "DEPOSIT",
                    currency = "EUR",
                    quantity = "0",
                    unitPrice = "0",
                    fee = "0",
                    cashAmount = "20",
                    occurredAtEpochMillis = 1,
                    brokerAccountId = "account-a",
                    accountAttribution = "ACCOUNT"
                )
            )

            // Force the second INSERT to fail after the outgoing leg was inserted.
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER reject_transfer_in
                BEFORE INSERT ON ledger_events
                WHEN NEW.id = 'transfer-in'
                BEGIN
                    SELECT RAISE(ABORT, 'forced transfer insert failure');
                END
                """.trimIndent()
            )

            try {
                dao.appendValidatedTransfer(
                    outgoing = LedgerEventEntity(
                        id = "transfer-out",
                        portfolioId = portfolioId,
                        instrumentId = null,
                        type = "TRANSFER_OUT",
                        currency = "EUR",
                        quantity = "0",
                        unitPrice = "0",
                        fee = "0",
                        cashAmount = "-10",
                        occurredAtEpochMillis = 2,
                        brokerAccountId = "account-a",
                        accountAttribution = "ACCOUNT",
                        transferId = "transfer"
                    ),
                    incoming = LedgerEventEntity(
                        id = "transfer-in",
                        portfolioId = portfolioId,
                        instrumentId = null,
                        type = "TRANSFER_IN",
                        currency = "EUR",
                        quantity = "0",
                        unitPrice = "0",
                        fee = "0",
                        cashAmount = "10",
                        occurredAtEpochMillis = 2,
                        brokerAccountId = "account-b",
                        accountAttribution = "ACCOUNT",
                        transferId = "transfer"
                    )
                )
                fail("Expected the incoming transfer insert to fail")
            } catch (exception: SQLiteConstraintException) {
                assertTrue(exception.message.orEmpty().contains("forced transfer insert failure"))
            }

            assertEquals(
                listOf("deposit"),
                dao.getLedgerEvents(portfolioId).map { it.id }
            )
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }
}
