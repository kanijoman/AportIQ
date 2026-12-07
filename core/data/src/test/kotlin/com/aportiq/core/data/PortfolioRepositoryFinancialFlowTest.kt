package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioRepositoryFinancialFlowTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var repository: PortfolioRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = PortfolioRepository(database.portfolioDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun listingAwareBuyAndSellPersistIdentityAndProjectExactCashAndPosition() = runBlocking {
        repository.createPortfolio("Listing-aware flow", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val accountId = repository.ensureManualBrokerAccount(portfolio.id)
        val dao = database.portfolioDao()
        dao.insertInstrument(
            InstrumentEntity("instrument-abc", "ABC", "ABC Inc.", "USD", "EQUITY")
        )
        dao.insertListing(
            ListingEntity(
                id = "listing-xnas",
                instrumentId = "instrument-abc",
                mic = "XNAS",
                localSymbol = "ABC",
                tradingCurrency = "USD",
                timezone = "America/New_York",
                calendarId = "XNAS",
                status = "ACTIVE"
            )
        )

        repository.appendEvent(
            LedgerEventEntity(
                id = "deposit-usd",
                portfolioId = portfolio.id,
                instrumentId = null,
                type = "DEPOSIT",
                currency = "USD",
                quantity = "0",
                unitPrice = "0",
                fee = "0",
                cashAmount = "200",
                occurredAtEpochMillis = 1,
                brokerAccountId = accountId,
                accountAttribution = "ACCOUNT"
            )
        )
        repository.appendEvent(
            LedgerEventEntity(
                id = "buy-abc",
                portfolioId = portfolio.id,
                instrumentId = "instrument-abc",
                type = "BUY",
                currency = "USD",
                quantity = "2",
                unitPrice = "50",
                fee = "1",
                cashAmount = "-101",
                occurredAtEpochMillis = 2,
                brokerAccountId = accountId,
                accountAttribution = "ACCOUNT",
                listingId = "listing-xnas"
            )
        )
        repository.appendEvent(
            LedgerEventEntity(
                id = "sell-abc",
                portfolioId = portfolio.id,
                instrumentId = "instrument-abc",
                type = "SELL",
                currency = "USD",
                quantity = "1",
                unitPrice = "60",
                fee = "1",
                cashAmount = "59",
                occurredAtEpochMillis = 3,
                brokerAccountId = accountId,
                accountAttribution = "ACCOUNT",
                listingId = "listing-xnas"
            )
        )

        val persisted = repository.ledgerEvents(portfolio.id)
        assertEquals(listOf("deposit-usd", "buy-abc", "sell-abc"), persisted.map { it.id })
        persisted.drop(1).forEach { event ->
            assertEquals(portfolio.id, event.portfolioId)
            assertEquals(accountId, event.brokerAccountId)
            assertEquals("ACCOUNT", event.accountAttribution)
            assertEquals("instrument-abc", event.instrumentId)
            assertEquals("listing-xnas", event.listingId)
            assertEquals("USD", event.currency)
        }

        val projection = LedgerProjector.projectDetailed(persisted.map { row ->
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
                accountAttribution = AccountAttribution.valueOf(row.accountAttribution),
                transferId = row.transferId,
                reversesTransferId = row.reversesTransferId,
                listingId = row.listingId
            )
        })

        val account = projection.accounts.getValue(accountId)
        assertEquals(0, BigDecimal("158").compareTo(account.cashByCurrency.getValue("USD")))
        val positionKey = "listing:listing-xnas"
        val position = account.positions.getValue(positionKey)
        assertEquals("instrument-abc", position.instrumentId)
        assertEquals("listing-xnas", position.listingId)
        assertEquals("USD", position.currency)
        assertEquals(0, BigDecimal("1").compareTo(position.quantity))
        assertEquals(0, BigDecimal("50.5").compareTo(position.averageCost))
        assertEquals(0, BigDecimal("158").compareTo(projection.consolidated.cashByCurrency.getValue("USD")))
        val consolidatedPosition = projection.consolidated.positions.getValue(positionKey)
        assertEquals("instrument-abc", consolidatedPosition.instrumentId)
        assertEquals("listing-xnas", consolidatedPosition.listingId)
        assertEquals(0, BigDecimal("1").compareTo(consolidatedPosition.quantity))
    }
}
