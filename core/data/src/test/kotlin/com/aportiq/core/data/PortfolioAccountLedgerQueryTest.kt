package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.LedgerException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioAccountLedgerQueryTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var repository: PortfolioRepository

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = PortfolioRepository(database.portfolioDao())
    }

    @After fun tearDown() { database.close() }

    @Test fun accountQueryReturnsOnlyEventsAttributedToThatAccountInStableOrder() = runBlocking {
        repository.createPortfolio("Cartera", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val dao = database.portfolioDao()
        dao.insertBrokerAccount(BrokerAccountEntity("account-a", "TEST", "Cuenta A"))
        dao.insertBrokerAccount(BrokerAccountEntity("account-b", "TEST", "Cuenta B"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-a"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-b"))

        repository.appendEvent(LedgerEventEntity(
            "a-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1,
            brokerAccountId = "account-a", accountAttribution = "ACCOUNT"
        ))
        repository.appendEvent(LedgerEventEntity(
            "portfolio-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "25", 2,
            accountAttribution = "PORTFOLIO"
        ))
        repository.appendEvent(LedgerEventEntity(
            "b-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "50", 3,
            brokerAccountId = "account-b", accountAttribution = "ACCOUNT"
        ))
        repository.appendEvent(LedgerEventEntity(
            "a-2", portfolio.id, null, "WITHDRAWAL", "EUR", "0", "0", "0", "-10", 4,
            brokerAccountId = "account-a", accountAttribution = "ACCOUNT"
        ))

        assertEquals(listOf("Cuenta A", "Cuenta B"), repository.brokerAccounts(portfolio.id).map { it.displayName })
        assertEquals(listOf("a-1", "a-2"), repository.ledgerEventsForAccount(portfolio.id, "account-a").map { it.id })
        assertEquals(listOf("b-1"), repository.ledgerEventsForAccount(portfolio.id, "account-b").map { it.id })
    }

    @Test fun accountQueryRejectsAnAccountNotLinkedToThePortfolio() = runBlocking {
        repository.createPortfolio("Cartera", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        try {
            repository.ledgerEventsForAccount(portfolio.id, "unlinked")
            fail("Expected account membership rejection")
        } catch (_: IllegalArgumentException) { }
    }
}
