package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.BrokerExecution
import com.aportiq.core.domain.BrokerOrder
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderStatus
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.BrokerTimeInForce
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PaperTradingRepositoryTest {
    private lateinit var db: PortfolioDatabase
    private lateinit var portfolioId: String
    private lateinit var accountId: String
    private lateinit var paper: PaperTradingRepository
    private val now = 10_000L

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        val portfolios = PortfolioRepository(db.portfolioDao())
        portfolios.createPortfolio("Paper", "EUR")
        val portfolio = portfolios.observePortfolios().let { it.first().single() }
        portfolioId = portfolio.id
        accountId = portfolios.createManualBrokerAccount(portfolioId, "Paper account").id
        db.portfolioDao().insertInstrument(InstrumentEntity("instrument-1", "ABC", "ABC", "EUR", "EQUITY"))
        db.portfolioDao().insertListing(ListingEntity(
            "listing-1", "instrument-1", "XPAR", "ABC", "EUR",
            "Europe/Paris", "XPAR", "ACTIVE"
        ))
        portfolios.appendEvent(LedgerEventEntity(
            "fund-paper", portfolioId, null, "DEPOSIT", "EUR", "0", "0", "0", "1000", 1,
            brokerAccountId = accountId, accountAttribution = "ACCOUNT"
        ))
        paper = PaperTradingRepository(db.portfolioDao())
    }

    @After fun tearDown() { db.close() }

    private suspend fun proposal() = paper.proposeOrder(
        portfolioId, accountId, "instrument-1", "listing-1", "request-v1", now, "proposal-1"
    )

    private fun order() = BrokerOrder(
        brokerOrderId = "paper-order-1", clientOrderId = "client-1", accountId = accountId,
        instrumentId = "instrument-1", side = BrokerOrderSide.BUY, orderType = BrokerOrderType.MARKET,
        quantity = BigDecimal("2"), filledQuantity = BigDecimal("2"), limitPrice = null, stopPrice = null,
        currency = "EUR", timeInForce = BrokerTimeInForce.DAY, status = BrokerOrderStatus.FILLED,
        submittedAtEpochMillis = now, updatedAtEpochMillis = now
    )

    private fun fill() = BrokerExecution(
        executionId = "execution-1", brokerOrderId = "paper-order-1", accountId = accountId,
        instrumentId = "instrument-1", side = BrokerOrderSide.BUY, quantity = BigDecimal("2"),
        price = BigDecimal("10"), fee = BigDecimal("1"), currency = "EUR",
        executedAtEpochMillis = now + 1
    )

    @Test fun orderCannotBePersistedOrFilledUntilHumanApproval() = runBlocking {
        proposal()
        try {
            paper.persistApprovedOrder("proposal-1", order(), "order-v1", now)
            fail("Unapproved proposal must not produce a persisted order")
        } catch (_: IllegalArgumentException) { }
        paper.approveProposal("proposal-1", "operator-1", now + 1, approvedQuotePayload = "quote-v1", note = "reviewed")
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        assertTrue(paper.recordExecution("paper-order-1", fill()))
        assertEquals(1, paper.executionsForOrder("paper-order-1").size)
    }

    @Test fun executionAndLedgerAreAtomicAndIdempotent() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1, approvedQuotePayload = "quote-v1")
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        assertTrue(paper.recordExecution("paper-order-1", fill()))
        assertFalse(paper.recordExecution("paper-order-1", fill()))
        val ledger = PortfolioRepository(db.portfolioDao()).ledgerEvents(portfolioId)
        assertEquals(listOf("fund-paper", "paper-fill-execution-1"), ledger.map { it.id })
        assertEquals("-21", BigDecimal(ledger.last().cashAmount).stripTrailingZeros().toPlainString())
        assertEquals(1, paper.executionsForOrder("paper-order-1").size)
    }

    @Test fun reusedExecutionIdWithDifferentEconomicsIsRejectedWithoutLedgerMutation() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1, approvedQuotePayload = "quote-v1")
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        assertTrue(paper.recordExecution("paper-order-1", fill()))
        try {
            paper.recordExecution("paper-order-1", fill().copy(price = BigDecimal("11")))
            fail("Execution id collision must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertEquals(2, PortfolioRepository(db.portfolioDao()).ledgerEvents(portfolioId).size)
    }

    @Test fun brokerStateSurvivesRepositoryRecreationAndCannotCrossPortfolio() = runBlocking {
        paper.saveBrokerState(portfolioId, accountId, 1, "opaque-state-v1", now)
        val restored = PaperTradingRepository(db.portfolioDao()).restoreBrokerState(portfolioId, accountId)
        assertEquals("opaque-state-v1", restored?.statePayload)
        assertEquals(1, restored?.schemaVersion)
        try {
            paper.restoreBrokerState("another-portfolio", accountId)
            fail("Cross-portfolio state access must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun approvedProposalCannotBeSubmittedWithChangedEconomicRequest() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1, approvedQuotePayload = "quote-v1", note = "reviewed")
        paper.validateApprovedRequest("proposal-1", "request-v1")
        try {
            paper.validateApprovedRequest("proposal-1", "request-v2")
            fail("Approval must be bound to the exact approved request payload")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun approvalIsBoundToTheExactObservedQuotePayload() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1, approvedQuotePayload = "quote-v1")
        paper.validateApprovedQuote("proposal-1", "quote-v1")
        assertEquals("quote-v1", paper.proposalsForPortfolio(portfolioId).single().approvedQuotePayload)
        try {
            paper.validateApprovedQuote("proposal-1", "quote-v2")
            fail("A changed quote must require a fresh human approval")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun approvedProposalCanBeReapprovedWhenQuoteOrCostPolicyChangesBeforeSubmission() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1, approvedQuotePayload = "quote-v1", note = "initial")
        paper.approveProposal("proposal-1", "operator-1", now + 2, approvedQuotePayload = "quote-v2", note = "fresh quote")
        paper.validateApprovedQuote("proposal-1", "quote-v2")
        try {
            paper.validateApprovedQuote("proposal-1", "quote-v1")
            fail("Old quote approval must no longer be valid")
        } catch (_: IllegalArgumentException) { }
        assertTrue(paper.proposalsForPortfolio(portfolioId).single().decisionNote!!.contains("initial"))
        assertTrue(paper.proposalsForPortfolio(portfolioId).single().decisionNote!!.contains("fresh quote"))
    }

    @Test fun migratedApprovalWithoutQuoteCanBeRenewedBeforeAnyOrderExists() = runBlocking {
        proposal()
        assertEquals(
            1,
            db.portfolioDao().decidePaperProposal(
                "proposal-1", "APPROVED", now + 1, "operator-1", "legacy approval", null
            )
        )
        paper.approveProposal("proposal-1", "operator-1", now + 2, approvedQuotePayload = "quote-v2", note = "quote renewal")
        paper.validateApprovedQuote("proposal-1", "quote-v2")
    }

    @Test fun submittedProposalCannotBeReapprovedAgainstAnotherQuote() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1, approvedQuotePayload = "quote-v1")
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        try {
            paper.approveProposal("proposal-1", "operator-1", now + 3, approvedQuotePayload = "quote-v2")
            fail("A submitted proposal cannot be reapproved against a new quote")
        } catch (_: IllegalArgumentException) { }
        paper.validateApprovedQuote("proposal-1", "quote-v1")
    }

    @Test fun approvalCannotBeRecordedWithoutAQuoteSnapshot() = runBlocking {
        proposal()
        try {
            paper.approveProposal("proposal-1", "operator-1", now + 1, approvedQuotePayload = "")
            fail("Approval without a quote snapshot must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertEquals("PENDING", paper.proposalsForPortfolio(portfolioId).single().status)
    }

    @Test fun rejectedProposalCannotPersistOrders() = runBlocking {
        proposal()
        paper.rejectProposal("proposal-1", "operator-1", now + 1, "risk limit")
        try {
            paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
            fail("Rejected proposal must not produce an order")
        } catch (_: IllegalArgumentException) { }
    }
}
