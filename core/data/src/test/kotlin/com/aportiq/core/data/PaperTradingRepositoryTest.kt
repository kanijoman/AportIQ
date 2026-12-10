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
import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.ExecutionAuditEventType
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.ProposalOrigin
import java.math.BigDecimal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
    private lateinit var decisions: PreTradeDecisionRepository
    private val now = 10_000L

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        val portfolios = PortfolioRepository(db.portfolioDao())
        portfolios.createPortfolio("Paper", "EUR")
        val portfolio = portfolios.observePortfolios().let { it.first().single() }
        portfolioId = portfolio.id
        accountId = portfolios.createManualBrokerAccount(portfolioId, "Paper account", BrokerAccountMode.PAPER).id
        db.portfolioDao().insertInstrument(InstrumentEntity("instrument-1", "ABC", "ABC", "EUR", "EQUITY"))
        db.portfolioDao().insertListing(ListingEntity(
            "listing-1", "instrument-1", "XPAR", "ABC", "EUR",
            "Europe/Paris", "XPAR", "ACTIVE"
        ))
        portfolios.appendEvent(LedgerEventEntity(
            "fund-paper", portfolioId, null, "DEPOSIT", "EUR", "0", "0", "0", "1000", 1,
            brokerAccountId = accountId, accountAttribution = "ACCOUNT"
        ))
        decisions = PreTradeDecisionRepository(db.preTradeDecisionDao())
        paper = PaperTradingRepository(db.portfolioDao(), db.preTradeDecisionDao(), db.transactionRunner())
    }

    @After fun tearDown() { db.close() }

    /** A pending proposal that already passed the pre-trade gate, as the use case leaves it before approval. */
    private suspend fun proposal() = proposalWithoutDecision().also { recordDecision() }

    private suspend fun proposalWithoutDecision() = paper.proposeOrder(
        portfolioId, accountId, "instrument-1", "listing-1", "request-v1", now, "proposal-1"
    )

    private suspend fun recordDecision(
        payload: String = "request-v1",
        status: PreTradeDecisionStatus = PreTradeDecisionStatus.APPROVED,
        at: Long = now
    ) = decisions.record(
        PreTradeDecisionRecord(
            proposalId = "proposal-1", proposalPayloadDigest = PreTradeDecisionRecord.payloadDigest(payload),
            origin = ProposalOrigin.MANUAL, status = status,
            reasons = if (status == PreTradeDecisionStatus.APPROVED) emptyList()
            else listOf(PreTradeRejectionReason.KILL_SWITCH_ACTIVE),
            profileId = "portfolio-$portfolioId", profileVersion = 1, policyVersion = AportIqRiskPolicy.VERSION,
            evaluatedAtEpochMillis = at
        )
    )

    private suspend fun assertApprovalRefused(at: Long = now + 1) {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { paper.approveProposal("proposal-1", "operator-1", at, "reviewed") }
        }
        assertTrue(failure.message, failure.message!!.contains("pre-trade decision"))
        assertEquals("PENDING", db.portfolioDao().getPaperProposal("proposal-1")?.status)
    }

    /** #294 (R1 of the audit): a human approval used to go straight to the broker with no risk decision at all. */
    @Test fun approvalWithoutAPreTradeDecisionIsRefusedRegression() = runBlocking {
        proposalWithoutDecision()
        assertApprovalRefused()
    }

    @Test fun approvalNeedsTheLatestDecisionToApproveThisExactPayloadRecently() = runBlocking {
        proposalWithoutDecision()
        recordDecision(payload = "request-v2")
        assertApprovalRefused()
        recordDecision()
        assertApprovalRefused(at = now + AportIqRiskPolicy.DECISION_VALIDITY_MILLIS + 1)
        recordDecision(status = PreTradeDecisionStatus.REJECTED)
        assertApprovalRefused()

        recordDecision()
        assertEquals("APPROVED", paper.approveProposal("proposal-1", "operator-1", now + 1, "reviewed").status)
    }

    /**
     * Regression (CodeRabbit on #295): a rejection recorded between reading the latest decision and approving used to
     * slip in, leaving an approved proposal whose latest decision rejects it. The check and the approval are one
     * transaction now, so a competing write waits until the approval is committed.
     */
    @Test fun aDecisionRecordedDuringTheApprovalCannotSlipBetweenTheCheckAndTheUpdateRegression() = runBlocking {
        proposal()
        val realDecisions = db.preTradeDecisionDao()
        var competingWriteLandedMidApproval: Boolean? = null
        val racingDecisions = object : PreTradeDecisionDao by realDecisions {
            override suspend fun latestFor(proposalId: String): PreTradeDecisionEntity? {
                val latest = realDecisions.latestFor(proposalId)
                val competing = CoroutineScope(Dispatchers.IO).launch {
                    recordDecision(status = PreTradeDecisionStatus.REJECTED, at = now + 1)
                }
                competingWriteLandedMidApproval = withTimeoutOrNull(1_000L) { competing.join() } != null
                return latest
            }
        }
        val racing = PaperTradingRepository(db.portfolioDao(), racingDecisions, db.transactionRunner())

        racing.approveProposal("proposal-1", "operator-1", now + 2, "reviewed")

        assertEquals(false, competingWriteLandedMidApproval)
    }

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
        paper.approveProposal("proposal-1", "operator-1", now + 1, "reviewed")
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        assertTrue(paper.recordExecution("paper-order-1", fill()))
        assertEquals(1, paper.executionsForOrder("paper-order-1").size)
    }

    @Test fun executionAndLedgerAreAtomicAndIdempotent() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1)
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        assertTrue(paper.recordExecution("paper-order-1", fill()))
        assertFalse(paper.recordExecution("paper-order-1", fill()))
        val ledger = PortfolioRepository(db.portfolioDao()).ledgerEventsWithPaper(portfolioId)
        assertEquals(listOf("fund-paper", "paper-fill-execution-1"), ledger.map { it.id })
        assertEquals("-21", BigDecimal(ledger.last().cashAmount).stripTrailingZeros().toPlainString())
        assertEquals(1, paper.executionsForOrder("paper-order-1").size)
    }

    @Test fun reusedExecutionIdWithDifferentEconomicsIsRejectedWithoutLedgerMutation() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1)
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        assertTrue(paper.recordExecution("paper-order-1", fill()))
        try {
            paper.recordExecution("paper-order-1", fill().copy(price = BigDecimal("11")))
            fail("Execution id collision must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertEquals(2, PortfolioRepository(db.portfolioDao()).ledgerEventsWithPaper(portfolioId).size)
    }

    @Test fun brokerStateSurvivesRepositoryRecreationAndCannotCrossPortfolio() = runBlocking {
        paper.saveBrokerState(portfolioId, accountId, 1, "opaque-state-v1", now)
        val restored = PaperTradingRepository(db.portfolioDao(), db.preTradeDecisionDao(), db.transactionRunner())
            .restoreBrokerState(portfolioId, accountId)
        assertEquals("opaque-state-v1", restored?.statePayload)
        assertEquals(1, restored?.schemaVersion)
        try {
            paper.restoreBrokerState("another-portfolio", accountId)
            fail("Cross-portfolio state access must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun approvedProposalCannotBeSubmittedWithChangedEconomicRequest() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1, "reviewed")
        paper.validateApprovedRequest("proposal-1", "request-v1")
        try {
            paper.validateApprovedRequest("proposal-1", "request-v2")
            fail("Approval must be bound to the exact approved request payload")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun rejectedProposalCannotPersistOrders() = runBlocking {
        proposal()
        paper.rejectProposal("proposal-1", "operator-1", now + 1, "risk limit")
        try {
            paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
            fail("Rejected proposal must not produce an order")
        } catch (_: IllegalArgumentException) { }
    }
    @Test fun paperProposalApprovalAndFillAreRecordedWithOneCorrelationId() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1, "reviewed")
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        paper.recordExecution("paper-order-1", fill())

        val events = ExecutionAuditRepository(db.portfolioDao())
            .eventsForCorrelation("proposal-1")

        assertEquals(
            listOf(
                ExecutionAuditEventType.PROPOSAL_CREATED,
                ExecutionAuditEventType.PROPOSAL_APPROVED,
                ExecutionAuditEventType.FILL_RECORDED
            ),
            events.map { it.eventType }
        )
        assertEquals(listOf(1L, 2L, 3L), events.map { it.sequenceNumber })
        assertEquals("paper-order-1", events.last().orderId)
        assertEquals("execution-1", events.last().executionId)
    }

    @Test fun rejectedProposalRetainsItsRejectionInAuditHistory() = runBlocking {
        proposal()
        paper.rejectProposal("proposal-1", "operator-1", now + 1, "risk limit")

        val events = ExecutionAuditRepository(db.portfolioDao())
            .eventsForCorrelation("proposal-1")

        assertEquals(
            listOf(ExecutionAuditEventType.PROPOSAL_CREATED, ExecutionAuditEventType.PROPOSAL_REJECTED),
            events.map { it.eventType }
        )
        assertEquals(listOf("HUMAN_REJECTION"), events.last().reasonCodes)
        assertEquals("REJECTED", events.last().outcome.name)
    }

    /** The audit store goes down: any audit insert aborts, as a failing writer would. */
    private fun breakTheAuditStore() = db.openHelper.writableDatabase.execSQL(
        "CREATE TRIGGER audit_down BEFORE INSERT ON execution_audit_events " +
            "BEGIN SELECT RAISE(ABORT, 'audit down'); END"
    )

    /** The write fails because of the audit store, not because an earlier validation refused it. */
    private fun assertAuditDown(write: suspend () -> Unit) {
        val failure = assertThrows(Exception::class.java) { runBlocking { write() } }
        generateSequence<Throwable>(failure) { it.cause }.any { it.message.orEmpty().contains("audit down") }
            .also { assertTrue("expected an audit failure but got: $failure", it) }
    }

    /** #214: the business row used to be committed before the audit append, so a failing append left it unaudited. */
    @Test fun aProposalIsNotPersistedWhenItsAuditAppendFailsRegression() = runBlocking {
        breakTheAuditStore()

        assertAuditDown { proposalWithoutDecision() }

        assertEquals(emptyList<PaperOrderProposalEntity>(), paper.proposalsForPortfolio(portfolioId))
    }

    @Test fun aRejectionIsNotPersistedWhenItsAuditAppendFailsRegression() = runBlocking {
        proposalWithoutDecision()
        breakTheAuditStore()

        assertAuditDown { paper.rejectProposal("proposal-1", "operator-1", now + 1, "no") }

        assertEquals("PENDING", db.portfolioDao().getPaperProposal("proposal-1")?.status)
    }

    @Test fun aFillIsNotPersistedWhenItsAuditAppendFailsRegression() = runBlocking {
        proposal()
        paper.approveProposal("proposal-1", "operator-1", now + 1)
        paper.persistApprovedOrder("proposal-1", order(), "order-v1", now + 2)
        breakTheAuditStore()

        assertAuditDown { paper.recordExecution("paper-order-1", fill()) }

        assertEquals(emptyList<PaperExecutionRecordEntity>(), paper.executionsForOrder("paper-order-1"))
        assertEquals(
            listOf("fund-paper"),
            PortfolioRepository(db.portfolioDao()).ledgerEventsWithPaper(portfolioId).map { it.id }
        )
    }
}
