package com.aportiq.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.aportiq.core.domain.LedgerException
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioRepositoryTest {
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
    fun persistsPortfolioAndLedgerEvents() = runBlocking {
        repository.createPortfolio("Largo plazo", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val instrument = repository.getOrCreateInstrument("abc", "EUR")

        repository.appendEvent(
            LedgerEventEntity(
                id = "deposit-1", portfolioId = portfolio.id, instrumentId = null,
                type = "DEPOSIT", currency = "EUR", quantity = "0", unitPrice = "0",
                fee = "0", cashAmount = "100", occurredAtEpochMillis = 1
            )
        )
        repository.appendEvent(
            LedgerEventEntity(
                id = "buy-1", portfolioId = portfolio.id, instrumentId = instrument.id,
                type = "BUY", currency = "EUR", quantity = "2", unitPrice = "10",
                fee = "1", cashAmount = "-21", occurredAtEpochMillis = 2
            )
        )

        val persisted = repository.ledgerEvents(portfolio.id)
        assertEquals(listOf("deposit-1", "buy-1"), persisted.map { it.id })
        assertEquals("Largo plazo", portfolio.name)
        assertEquals("EUR", portfolio.baseCurrency)
    }

    @Test
    fun invalidEventIsRejectedAndNotPersisted() = runBlocking {
        repository.createPortfolio("Ahorro", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val instrument = repository.getOrCreateInstrument("abc", "EUR")
        repository.appendEvent(
            LedgerEventEntity(
                id = "deposit-1", portfolioId = portfolio.id, instrumentId = null,
                type = "DEPOSIT", currency = "EUR", quantity = "0", unitPrice = "0",
                fee = "0", cashAmount = "50", occurredAtEpochMillis = 1
            )
        )

        try {
            repository.appendEvent(
                LedgerEventEntity(
                    id = "buy-invalid", portfolioId = portfolio.id, instrumentId = instrument.id,
                    type = "BUY", currency = "EUR", quantity = "2", unitPrice = "50",
                    fee = "0", cashAmount = "-100", occurredAtEpochMillis = 2
                )
            )
            fail("Expected insufficient cash rejection")
        } catch (_: LedgerException) {
            // Expected: the transaction must leave the ledger unchanged.
        }

        assertEquals(listOf("deposit-1"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test
    fun rejectsInstrumentCurrencyMismatchWithoutPersistingEvent() = runBlocking {
        repository.createPortfolio("Multidivisa", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val usdInstrument = repository.getOrCreateInstrument("USD1", "USD")
        repository.appendEvent(
            LedgerEventEntity(
                id = "deposit-eur", portfolioId = portfolio.id, instrumentId = null,
                type = "DEPOSIT", currency = "EUR", quantity = "0", unitPrice = "0",
                fee = "0", cashAmount = "100", occurredAtEpochMillis = 1
            )
        )

        try {
            repository.appendEvent(
                LedgerEventEntity(
                    id = "buy-wrong-currency", portfolioId = portfolio.id, instrumentId = usdInstrument.id,
                    type = "BUY", currency = "EUR", quantity = "1", unitPrice = "10",
                    fee = "0", cashAmount = "-10", occurredAtEpochMillis = 2
                )
            )
            fail("Expected instrument currency mismatch")
        } catch (_: IllegalArgumentException) {
            // The event is rejected before the ledger projection is changed.
        }

        assertEquals(listOf("deposit-eur"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test
    fun rejectsEventsForUnknownPortfolios() = runBlocking {
        try {
            repository.appendEvent(
                LedgerEventEntity(
                    id = UUID.randomUUID().toString(), portfolioId = "missing", instrumentId = null,
                    type = "DEPOSIT", currency = "EUR", quantity = "0", unitPrice = "0",
                    fee = "0", cashAmount = "10", occurredAtEpochMillis = 1
                )
            )
            fail("Expected foreign-key rejection")
        } catch (_: Exception) {
            // Room enforces portfolio ownership through the foreign key.
        }
    }
}
