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
    fun tearDown() { database.close() }

    @Test fun persistsPortfolioAndLedgerEvents() = runBlocking {
        repository.createPortfolio("Largo plazo", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val instrument = repository.getOrCreateInstrument("abc", "EUR")
        repository.appendEvent(LedgerEventEntity("deposit-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1))
        repository.appendEvent(LedgerEventEntity("buy-1", portfolio.id, instrument.id, "BUY", "EUR", "2", "10", "1", "-21", 2))
        val persisted = repository.ledgerEvents(portfolio.id)
        assertEquals(listOf("deposit-1", "buy-1"), persisted.map { it.id })
        assertEquals("Largo plazo", portfolio.name)
        assertEquals("EUR", portfolio.baseCurrency)
    }

    @Test fun invalidEventIsRejectedAndNotPersisted() = runBlocking {
        repository.createPortfolio("Ahorro", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val instrument = repository.getOrCreateInstrument("abc", "EUR")
        repository.appendEvent(LedgerEventEntity("deposit-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "50", 1))
        try {
            repository.appendEvent(LedgerEventEntity("buy-invalid", portfolio.id, instrument.id, "BUY", "EUR", "2", "50", "0", "-100", 2))
            fail("Expected insufficient cash rejection")
        } catch (_: LedgerException) { }
        assertEquals(listOf("deposit-1"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test fun rejectsInstrumentCurrencyMismatchWithoutPersistingEvent() = runBlocking {
        repository.createPortfolio("Multidivisa", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val usdInstrument = repository.getOrCreateInstrument("USD1", "USD")
        repository.appendEvent(LedgerEventEntity("deposit-eur", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1))
        try {
            repository.appendEvent(LedgerEventEntity("buy-wrong-currency", portfolio.id, usdInstrument.id, "BUY", "EUR", "1", "10", "0", "-10", 2))
            fail("Expected instrument currency mismatch")
        } catch (_: IllegalArgumentException) { }
        assertEquals(listOf("deposit-eur"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test fun persistsCompensatingEventAndProjectsOriginalOut() = runBlocking {
        repository.createPortfolio("Correcciones", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        repository.appendEvent(LedgerEventEntity("deposit-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1))
        val original = LedgerEventEntity("deposit-2", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "25", 2)
        repository.appendEvent(original)
        repository.appendEvent(original.copy(id = "deposit-2-reversal", occurredAtEpochMillis = 3, reversesEventId = original.id))

        val events = repository.ledgerEvents(portfolio.id).map {
            com.aportiq.core.domain.LedgerEvent(
                type = com.aportiq.core.domain.LedgerType.valueOf(it.type),
                currency = it.currency,
                cashAmount = it.cashAmount.toBigDecimal(),
                instrumentId = it.instrumentId,
                quantity = it.quantity.toBigDecimal(),
                unitPrice = it.unitPrice.toBigDecimal(),
                fee = it.fee.toBigDecimal(),
                occurredAtEpochMillis = it.occurredAtEpochMillis,
                id = it.id,
                reversesEventId = it.reversesEventId
            )
        }
        val snapshot = com.aportiq.core.domain.LedgerProjector.project(events)
        assertEquals(0, snapshot.cashByCurrency["EUR"]!!.compareTo(java.math.BigDecimal("100")))
        assertEquals(listOf("deposit-1", "deposit-2", "deposit-2-reversal"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test fun rejectsReversalFromAnotherPortfolio() = runBlocking {
        repository.createPortfolio("Uno", "EUR")
        val first = repository.observePortfolios().first().single()
        repository.createPortfolio("Dos", "EUR")
        val second = repository.observePortfolios().first().first { it.id != first.id }
        val original = LedgerEventEntity("deposit-1", first.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1)
        repository.appendEvent(original)
        try {
            repository.appendEvent(original.copy(id = "foreign-reversal", portfolioId = second.id, occurredAtEpochMillis = 2, reversesEventId = original.id))
            fail("Expected cross-portfolio reversal rejection")
        } catch (_: IllegalArgumentException) { }
        assertEquals(listOf("deposit-1"), repository.ledgerEvents(first.id).map { it.id })
        assertEquals(emptyList<LedgerEventEntity>(), repository.ledgerEvents(second.id))
    }

    @Test fun rejectsSecondReversalAndDuplicateEventId() = runBlocking {
        repository.createPortfolio("Unica", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val original = LedgerEventEntity("deposit-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1)
        repository.appendEvent(original)
        repository.appendEvent(original.copy(id = "reversal-1", occurredAtEpochMillis = 2, reversesEventId = original.id))
        try {
            repository.appendEvent(original.copy(id = "reversal-2", occurredAtEpochMillis = 3, reversesEventId = original.id))
            fail("Expected duplicate reversal rejection")
        } catch (_: IllegalArgumentException) { }
        try {
            repository.appendEvent(original.copy(cashAmount = "1"))
            fail("Expected duplicate event ID rejection")
        } catch (_: IllegalArgumentException) { }
        assertEquals(listOf("deposit-1", "reversal-1"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test fun rejectsEventsForUnknownPortfolios() = runBlocking {
        try {
            repository.appendEvent(LedgerEventEntity(UUID.randomUUID().toString(), "missing", null, "DEPOSIT", "EUR", "0", "0", "0", "10", 1))
            fail("Expected unknown portfolio rejection")
        } catch (_: IllegalArgumentException) { }
    }
}
