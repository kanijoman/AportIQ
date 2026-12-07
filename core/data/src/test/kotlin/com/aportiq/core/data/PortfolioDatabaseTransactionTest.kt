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
    fun enforcesInstrumentListingAndProviderMappingForeignKeysAndRestrictDeletes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-listing-fk-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "FK", "EUR", 1))
            dao.insertInstrument(InstrumentEntity("instrument", "ABC", "ABC Inc.", "EUR", "EQUITY"))
            val listing = ListingEntity(
                id = "listing", instrumentId = "instrument", mic = "XNAS",
                localSymbol = "ABC", tradingCurrency = "USD", timezone = "America/New_York",
                calendarId = "XNAS", status = "ACTIVE"
            )
            dao.insertListing(listing)
            dao.insertProviderMapping(
                ProviderInstrumentMappingEntity(
                    id = "mapping", providerId = "provider", listingId = "listing",
                    providerSymbol = "ABC.US", status = "VERIFIED"
                )
            )

            suspend fun assertConstraint(block: suspend () -> Unit) {
                try {
                    block()
                    fail("Expected SQLite foreign-key constraint to reject the operation")
                } catch (_: SQLiteConstraintException) {
                    // Expected: SQLite must enforce the declared foreign key.
                }
            }

            assertConstraint {
                database.openHelper.writableDatabase.execSQL("DELETE FROM instruments WHERE id = 'instrument'")
            }
            assertConstraint {
                database.openHelper.writableDatabase.execSQL("DELETE FROM listings WHERE id = 'listing'")
            }
            assertConstraint {
                dao.insertListing(listing.copy(id = "orphan-listing", instrumentId = "missing-instrument"))
            }
            assertConstraint {
                dao.insertProviderMapping(
                    ProviderInstrumentMappingEntity(
                        id = "orphan-mapping", providerId = "provider", listingId = "missing-listing",
                        providerSymbol = "MISSING", status = "VERIFIED"
                    )
                )
            }

            assertEquals("listing", dao.getListing("listing")?.id)
            assertEquals(listOf("mapping"), dao.getProviderMappingsForListing("listing").map { it.id })
            assertEquals(null, dao.getListing("orphan-listing"))
            assertTrue(dao.getProviderMappingsForListing("missing-listing").isEmpty())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun enforcesLedgerListingAndCompositePortfolioAccountForeignKeys() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-ledger-fk-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "Ledger FK", "EUR", 1))
            dao.insertBrokerAccount(BrokerAccountEntity("account", "TEST", "Account"))
            dao.insertBrokerAccount(BrokerAccountEntity("unlinked", "TEST", "Unlinked"))
            dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef("portfolio", "account"))
            dao.insertInstrument(InstrumentEntity("instrument", "ABC", "ABC Inc.", "EUR", "EQUITY"))
            dao.insertListing(
                ListingEntity(
                    id = "listing", instrumentId = "instrument", mic = "XNAS",
                    localSymbol = "ABC", tradingCurrency = "USD", timezone = "America/New_York",
                    calendarId = "XNAS", status = "ACTIVE"
                )
            )

            fun event(id: String, accountId: String?, listingId: String?) = LedgerEventEntity(
                id = id, portfolioId = "portfolio", instrumentId = "instrument", type = "BUY",
                currency = "USD", quantity = "1", unitPrice = "10", fee = "0",
                cashAmount = "-10", occurredAtEpochMillis = 2,
                brokerAccountId = accountId, accountAttribution = "ACCOUNT", listingId = listingId
            )
            suspend fun assertConstraint(block: suspend () -> Unit) {
                try {
                    block()
                    fail("Expected SQLite foreign-key constraint to reject the ledger row")
                } catch (_: SQLiteConstraintException) {
                    // Expected: invalid listing/account references must not reach storage.
                }
            }

            assertConstraint { dao.insertLedgerEvent(event("unknown-listing", "account", "missing-listing")) }
            assertConstraint { dao.insertLedgerEvent(event("unlinked-account", "unlinked", "listing")) }
            assertEquals(emptyList<LedgerEventEntity>(), dao.getLedgerEvents("portfolio"))

            dao.insertLedgerEvent(event("valid", "account", "listing"))
            assertEquals(listOf("valid"), dao.getLedgerEvents("portfolio").map { it.id })
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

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
