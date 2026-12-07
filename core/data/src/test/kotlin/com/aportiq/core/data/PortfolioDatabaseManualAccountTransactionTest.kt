package com.aportiq.core.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioDatabaseManualAccountTransactionTest {

    @Test
    fun manualAccountCreationRollsBackWhenPortfolioLinkInsertionFails() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-manual-account-rollback-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "Manual account", "EUR", 1))
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER reject_manual_account_link
                BEFORE INSERT ON portfolio_broker_accounts
                WHEN NEW.brokerAccountId = 'manual-portfolio'
                BEGIN
                    SELECT RAISE(ABORT, 'forced manual account link failure');
                END
                """.trimIndent()
            )

            try {
                dao.ensureManualBrokerAccount("portfolio")
                throw AssertionError("Expected the manual account link insertion to fail")
            } catch (exception: SQLiteConstraintException) {
                assertTrue(exception.message.orEmpty().contains("forced manual account link failure"))
            }

            val db = database.openHelper.writableDatabase
            assertEquals(
                0L,
                db.compileStatement("SELECT COUNT(*) FROM broker_accounts WHERE id = 'manual-portfolio'")
                    .simpleQueryForLong()
            )
            assertEquals(
                0L,
                db.compileStatement("SELECT COUNT(*) FROM portfolio_broker_accounts WHERE brokerAccountId = 'manual-portfolio'")
                    .simpleQueryForLong()
            )
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun ensureManualBrokerAccountIsIdempotentAcrossRepeatedCalls() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "aportiq-manual-account-idempotency-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.portfolioDao()
            dao.insertPortfolio(PortfolioEntity("portfolio", "Manual account", "EUR", 1))

            val first = dao.ensureManualBrokerAccount("portfolio")
            val second = dao.ensureManualBrokerAccount("portfolio")

            assertEquals("manual-portfolio", first)
            assertEquals(first, second)
            assertEquals(
                listOf("manual-portfolio"),
                dao.getBrokerAccountsForPortfolio("portfolio").map { it.id }
            )
            val db = database.openHelper.writableDatabase
            assertEquals(
                1L,
                db.compileStatement("SELECT COUNT(*) FROM broker_accounts WHERE id = 'manual-portfolio'")
                    .simpleQueryForLong()
            )
            assertEquals(
                1L,
                db.compileStatement("SELECT COUNT(*) FROM portfolio_broker_accounts WHERE portfolioId = 'portfolio' AND brokerAccountId = 'manual-portfolio'")
                    .simpleQueryForLong()
            )
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }
}
