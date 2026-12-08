package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.ExecutionAuditEvent
import com.aportiq.core.domain.ExecutionAuditEventType
import com.aportiq.core.domain.ExecutionAuditOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExecutionAuditRepositoryTest {
    private lateinit var db: PortfolioDatabase
    private lateinit var repository: ExecutionAuditRepository
    private lateinit var portfolioId: String

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        val portfolios = PortfolioRepository(db.portfolioDao())
        portfolios.createPortfolio("Audit", "EUR")
        portfolioId = portfolios.observePortfolios().first().single().id
        repository = ExecutionAuditRepository(db.portfolioDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun event(
        id: String,
        sequence: Long,
        correlationId: String = "operation-1",
        type: ExecutionAuditEventType = ExecutionAuditEventType.RISK_EVALUATED
    ) = ExecutionAuditEvent(
        eventId = id,
        correlationId = correlationId,
        portfolioId = portfolioId,
        brokerAccountId = "paper-account-1",
        proposalId = "proposal-1",
        orderId = null,
        executionId = null,
        eventType = type,
        outcome = ExecutionAuditOutcome.INFO,
        occurredAtEpochMillis = sequence * 1_000L,
        sequenceNumber = sequence,
        reasonCodes = emptyList(),
        riskProfileId = "balanced-eod",
        riskProfileVersion = 1,
        sourceId = "aportiq-paper"
    )

    @Test
    fun appendsEventsInStrictPortfolioSequenceAndReadsChronologically() = runBlocking {
        assertTrue(repository.append(event("event-1", 1)))
        assertTrue(repository.append(event("event-2", 2, type = ExecutionAuditEventType.PROPOSAL_CREATED)))

        val events = repository.eventsForPortfolio(portfolioId)

        assertEquals(listOf("event-1", "event-2"), events.map { it.eventId })
        assertEquals(listOf(1L, 2L), events.map { it.sequenceNumber })
    }

    @Test
    fun exactDuplicateAppendIsIdempotentButChangedEventIdCollisionIsRejected() = runBlocking {
        val first = event("event-1", 1)
        assertTrue(repository.append(first))
        assertFalse(repository.append(first))
        try {
            repository.append(first.copy(outcome = ExecutionAuditOutcome.FAILED))
            throw AssertionError("Event ID collision must be rejected")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(listOf(first), repository.eventsForPortfolio(portfolioId))
    }

    @Test
    fun rejectsSequenceGapsAndCrossPortfolioReads() = runBlocking {
        try {
            repository.append(event("event-2", 2))
            throw AssertionError("Sequence gaps must be rejected")
        } catch (_: IllegalArgumentException) {
        }
        assertTrue(repository.eventsForPortfolio("unknown-portfolio").isEmpty())
    }

    @Test
    fun correlationLookupReturnsOnlyEventsForTheRequestedOperation() = runBlocking {
        repository.append(event("event-1", 1, correlationId = "operation-1"))
        repository.append(event("event-2", 2, correlationId = "operation-2"))

        assertEquals(listOf("event-1"), repository.eventsForCorrelation("operation-1").map { it.eventId })
    }
}
