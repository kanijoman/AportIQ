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

    @Test
    fun accountCreationRollsBackWhenPortfolioLinkInsertionFails() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-account-rollback-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "Account rollback", "EUR", 1))
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER reject_account_link
                BEFORE INSERT ON portfolio_broker_accounts
                WHEN NEW.brokerAccountId = 'account-fails'
                BEGIN
                    SELECT RAISE(ABORT, 'forced account link failure');
                END
                """.trimIndent()
            )

            try {
                dao.createBrokerAccountForPortfolio(
                    "portfolio",
                    BrokerAccountEntity("account-fails", "TEST", "Account")
                )
                fail("Expected the portfolio link insertion to fail")
            } catch (exception: SQLiteConstraintException) {
                assertTrue(exception.message.orEmpty().contains("forced account link failure"))
            }

            val db = database.openHelper.writableDatabase
            assertEquals(0L, db.compileStatement(
                "SELECT COUNT(*) FROM broker_accounts WHERE id = 'account-fails'"
            ).simpleQueryForLong())
            assertEquals(0L, db.compileStatement(
                "SELECT COUNT(*) FROM portfolio_broker_accounts WHERE brokerAccountId = 'account-fails'"
            ).simpleQueryForLong())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun instrumentCreationRollsBackWhenListingInsertionFails() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-instrument-listing-rollback-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER reject_listing_insert
                BEFORE INSERT ON listings
                WHEN NEW.id = 'listing-fails'
                BEGIN
                    SELECT RAISE(ABORT, 'forced listing insert failure');
                END
                """.trimIndent()
            )

            try {
                dao.insertInstrumentWithListing(
                    InstrumentEntity("instrument-fails", "ABC", "ABC Inc.", "EUR", "EQUITY"),
                    ListingEntity(
                        id = "listing-fails",
                        instrumentId = "instrument-fails",
                        mic = "XNAS",
                        localSymbol = "ABC",
                        tradingCurrency = "USD",
                        timezone = "America/New_York",
                        calendarId = "XNAS",
                        status = "ACTIVE"
                    )
                )
                fail("Expected the listing insertion to fail")
            } catch (exception: SQLiteConstraintException) {
                assertTrue(exception.message.orEmpty().contains("forced listing insert failure"))
            }

            assertEquals(null, dao.getInstrument("instrument-fails"))
            assertTrue(dao.getListingsForInstrument("instrument-fails").isEmpty())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun transferCorrectionRollsBackFirstLegWhenSecondInsertFails() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-transfer-correction-rollback-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            val portfolioId = "portfolio"
            dao.insertPortfolio(PortfolioEntity(portfolioId, "Correction rollback", "EUR", 1))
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
            dao.appendValidatedTransfer(
                outgoing = LedgerEventEntity(
                    id = "original-out",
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
                    transferId = "original-transfer"
                ),
                incoming = LedgerEventEntity(
                    id = "original-in",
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
                    transferId = "original-transfer"
                )
            )

            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER reject_correction_in
                BEFORE INSERT ON ledger_events
                WHEN NEW.id = 'correction-in'
                BEGIN
                    SELECT RAISE(ABORT, 'forced correction insert failure');
                END
                """.trimIndent()
            )

            try {
                dao.appendValidatedTransferCorrection(
                    originalTransferId = "original-transfer",
                    outgoing = LedgerEventEntity(
                        id = "correction-out",
                        portfolioId = portfolioId,
                        instrumentId = null,
                        type = "TRANSFER_OUT",
                        currency = "EUR",
                        quantity = "0",
                        unitPrice = "0",
                        fee = "0",
                        cashAmount = "-10",
                        occurredAtEpochMillis = 3,
                        brokerAccountId = "account-b",
                        accountAttribution = "ACCOUNT",
                        transferId = "correction-transfer",
                        reversesTransferId = "original-transfer"
                    ),
                    incoming = LedgerEventEntity(
                        id = "correction-in",
                        portfolioId = portfolioId,
                        instrumentId = null,
                        type = "TRANSFER_IN",
                        currency = "EUR",
                        quantity = "0",
                        unitPrice = "0",
                        fee = "0",
                        cashAmount = "10",
                        occurredAtEpochMillis = 3,
                        brokerAccountId = "account-a",
                        accountAttribution = "ACCOUNT",
                        transferId = "correction-transfer",
                        reversesTransferId = "original-transfer"
                    )
                )
                fail("Expected the incoming correction leg to fail")
            } catch (exception: SQLiteConstraintException) {
                assertTrue(exception.message.orEmpty().contains("forced correction insert failure"))
            }

            assertEquals(
                listOf("deposit", "original-out", "original-in"),
                dao.getLedgerEvents(portfolioId).map { it.id }
            )
            assertEquals(
                emptyList<LedgerEventEntity>(),
                dao.getLedgerEvents(portfolioId).filter { it.transferId == "correction-transfer" }
            )
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

}
