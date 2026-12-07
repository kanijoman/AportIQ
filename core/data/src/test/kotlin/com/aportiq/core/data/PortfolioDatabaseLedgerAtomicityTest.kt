package com.aportiq.core.data

import android.content.Context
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
class PortfolioDatabaseLedgerAtomicityTest {

    @Test
    fun onlyOneCompensatingEventCanReverseAnExistingLedgerEvent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-single-reversal-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "Reversal", "EUR", 1))
            dao.createBrokerAccountForPortfolio(
                "portfolio",
                BrokerAccountEntity("account", "TEST", "Account")
            )
            val original = LedgerEventEntity(
                id = "deposit",
                portfolioId = "portfolio",
                instrumentId = null,
                type = "DEPOSIT",
                currency = "EUR",
                quantity = "0",
                unitPrice = "0",
                fee = "0",
                cashAmount = "25",
                occurredAtEpochMillis = 1,
                brokerAccountId = "account",
                accountAttribution = "ACCOUNT"
            )
            dao.appendValidatedLedgerEvent(original)

            val reversal = original.copy(
                id = "deposit-reversal",
                occurredAtEpochMillis = 2,
                reversesEventId = original.id
            )
            dao.appendValidatedLedgerEvent(reversal)

            try {
                dao.appendValidatedLedgerEvent(
                    reversal.copy(id = "duplicate-deposit-reversal")
                )
                fail("A ledger event must not be reversed more than once")
            } catch (_: IllegalArgumentException) {
                // Expected: the existing reversal is detected before another row is inserted.
            }

            assertEquals(
                listOf("deposit", "deposit-reversal"),
                dao.getLedgerEvents("portfolio").map { it.id }
            )
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun transferWithAnExistingSecondLegIdDoesNotPersistTheFirstLeg() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-transfer-duplicate-id-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "Transfer duplicate", "EUR", 1))
            dao.createBrokerAccountForPortfolio(
                "portfolio",
                BrokerAccountEntity("account-a", "TEST", "Account A")
            )
            dao.createBrokerAccountForPortfolio(
                "portfolio",
                BrokerAccountEntity("account-b", "TEST", "Account B")
            )
            dao.appendValidatedLedgerEvent(
                LedgerEventEntity(
                    id = "existing-incoming",
                    portfolioId = "portfolio",
                    instrumentId = null,
                    type = "DEPOSIT",
                    currency = "EUR",
                    quantity = "0",
                    unitPrice = "0",
                    fee = "0",
                    cashAmount = "10",
                    occurredAtEpochMillis = 1,
                    brokerAccountId = "account-b",
                    accountAttribution = "ACCOUNT"
                )
            )

            try {
                dao.appendValidatedTransfer(
                    outgoing = transferLeg(
                        id = "new-outgoing",
                        type = "TRANSFER_OUT",
                        accountId = "account-a",
                        amount = "-10",
                        transferId = "new-transfer"
                    ),
                    incoming = transferLeg(
                        id = "existing-incoming",
                        type = "TRANSFER_IN",
                        accountId = "account-b",
                        amount = "10",
                        transferId = "new-transfer"
                    )
                )
                fail("The duplicate second-leg event ID must reject the complete transfer")
            } catch (_: IllegalArgumentException) {
                // Expected: validation rejects the pair before either leg is persisted.
            }

            assertEquals(
                listOf("existing-incoming"),
                dao.getLedgerEvents("portfolio").map { it.id }
            )
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun transferWithMismatchedCurrenciesPersistsNeitherLeg() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-transfer-currency-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "Transfer currency", "EUR", 1))
            dao.createBrokerAccountForPortfolio(
                "portfolio",
                BrokerAccountEntity("account-a", "TEST", "Account A")
            )
            dao.createBrokerAccountForPortfolio(
                "portfolio",
                BrokerAccountEntity("account-b", "TEST", "Account B")
            )

            try {
                dao.appendValidatedTransfer(
                    outgoing = transferLeg(
                        id = "currency-out",
                        type = "TRANSFER_OUT",
                        accountId = "account-a",
                        amount = "-10",
                        transferId = "currency-transfer",
                        currency = "EUR"
                    ),
                    incoming = transferLeg(
                        id = "currency-in",
                        type = "TRANSFER_IN",
                        accountId = "account-b",
                        amount = "10",
                        transferId = "currency-transfer",
                        currency = "USD"
                    )
                )
                fail("Transfer legs with different currencies must be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected: a transfer cannot move value between currencies implicitly.
            }

            assertTrue(dao.getLedgerEvents("portfolio").isEmpty())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun correctionWithoutAnExistingCompleteTransferPersistsNeitherLeg() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-transfer-correction-missing-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "Missing transfer", "EUR", 1))
            dao.createBrokerAccountForPortfolio(
                "portfolio",
                BrokerAccountEntity("account-a", "TEST", "Account A")
            )
            dao.createBrokerAccountForPortfolio(
                "portfolio",
                BrokerAccountEntity("account-b", "TEST", "Account B")
            )

            try {
                dao.appendValidatedTransferCorrection(
                    originalTransferId = "missing-original",
                    outgoing = transferLeg(
                        id = "correction-out",
                        type = "TRANSFER_OUT",
                        accountId = "account-a",
                        amount = "-10",
                        transferId = "correction-transfer",
                        reversesTransferId = "missing-original"
                    ),
                    incoming = transferLeg(
                        id = "correction-in",
                        type = "TRANSFER_IN",
                        accountId = "account-b",
                        amount = "10",
                        transferId = "correction-transfer",
                        reversesTransferId = "missing-original"
                    )
                )
                fail("A correction must reference an existing complete transfer")
            } catch (_: IllegalArgumentException) {
                // Expected: the original pair is checked before either correction leg is inserted.
            }

            assertTrue(dao.getLedgerEvents("portfolio").isEmpty())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    private fun transferLeg(
        id: String,
        type: String,
        accountId: String,
        amount: String,
        transferId: String,
        currency: String = "EUR",
        reversesTransferId: String? = null
    ) = LedgerEventEntity(
        id = id,
        portfolioId = "portfolio",
        instrumentId = null,
        type = type,
        currency = currency,
        quantity = "0",
        unitPrice = "0",
        fee = "0",
        cashAmount = amount,
        occurredAtEpochMillis = 2,
        brokerAccountId = accountId,
        accountAttribution = "ACCOUNT",
        transferId = transferId,
        reversesTransferId = reversesTransferId
    )
}
