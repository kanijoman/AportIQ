package com.aportiq.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.data.BrokerAccountMode
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.ListingEntity
import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.data.transactionRunner
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioRepository
import com.aportiq.core.data.PreTradeDecisionRepository
import com.aportiq.core.data.InstrumentEntity
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderSubmission
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.BrokerTimeInForce
import com.aportiq.core.data.DecisionDeniedException
import com.aportiq.core.domain.DecisionBasis
import com.aportiq.core.domain.MarketDenial
import com.aportiq.core.domain.PaperBroker
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.ProposalOrigin
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class PaperTradingRuntimeIntegrationTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var portfolioRepository: PortfolioRepository
    private lateinit var paperRepository: PaperTradingRepository
    private lateinit var portfolioId: String
    private lateinit var accountId: String
    private lateinit var marketData: MutablePaperMarketDataSource
    private lateinit var persistence: PaperBrokerPersistence

    private val listingId = "listing-xnas"
    private val instrumentId = "instrument-abc"
    private val now = 2_000L
    private val policy = PaperExecutionPolicy(
        maxQuoteAgeMillis = 10_000L,
        slippageBps = BigDecimal("10"),
        fixedFee = BigDecimal.ZERO,
        proportionalFeeRate = BigDecimal("0.001")
    )

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        portfolioRepository = PortfolioRepository(database.portfolioDao())
        portfolioRepository.createPortfolio("Paper integration", "USD")
        portfolioId = portfolioRepository.observePortfolios().let { it.first().single().id }
        accountId = portfolioRepository.createManualBrokerAccount(portfolioId, "USD paper", BrokerAccountMode.PAPER).id
        database.portfolioDao().insertInstrument(
            InstrumentEntity(instrumentId, "ABC", "ABC Inc.", "USD", "EQUITY")
        )
        database.portfolioDao().insertListing(
            ListingEntity(
                listingId, instrumentId, "XNAS", "ABC", "USD",
                "America/New_York", "XNAS", "ACTIVE"
            )
        )
        portfolioRepository.appendEvent(
            LedgerEventEntity(
                id = "initial-cash",
                portfolioId = portfolioId,
                instrumentId = null,
                type = "DEPOSIT",
                currency = "USD",
                quantity = "0",
                unitPrice = "0",
                fee = "0",
                cashAmount = "1000",
                occurredAtEpochMillis = 1L,
                brokerAccountId = accountId,
                accountAttribution = "ACCOUNT"
            )
        )
        paperRepository = PaperTradingRepository(
            database.portfolioDao(), database.preTradeDecisionDao(), database.transactionRunner()
        )
        marketData = MutablePaperMarketDataSource().apply {
            update(listingId, quote())
        }
        persistence = PaperBrokerPersistence(paperRepository)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun quote() = PaperMarketQuote(
        instrumentId = instrumentId,
        marketId = "XNAS",
        currency = "USD",
        bidPrice = BigDecimal("9.99"),
        askPrice = BigDecimal("10.00"),
        bidAvailableQuantity = BigDecimal("100"),
        askAvailableQuantity = BigDecimal("100"),
        observedAtEpochMillis = 1_000L,
        sessionOpen = true,
        sessionClosesAtEpochMillis = 10_000L
    )

    private fun runtime(clock: () -> Long = { now }) = PaperTradingRuntime(
        portfolioRepository = portfolioRepository,
        paperTradingRepository = paperRepository,
        persistence = persistence,
        marketDataSource = marketData,
        policy = policy,
        nowEpochMillis = clock
    )

    /** What the gate recorded: the quote of [quote()] with a 25 bps price guard and the runtime's cost policy. */
    private fun decisionBasis() = DecisionBasis(
        bidPrice = BigDecimal("9.99"), askPrice = BigDecimal("10.00"), quoteObservedAtEpochMillis = 1_000L,
        quoteSourceId = "EODHD", maxPriceDeviationBps = BigDecimal("25"), costs = policy
    )

    private suspend fun approvedMarketProposal(
        clientOrderId: String = "client-order-1",
        limitPrice: BigDecimal? = null,
        basis: DecisionBasis? = decisionBasis()
    ): Pair<String, BrokerOrderRequest> {
        val request = BrokerOrderRequest(
            clientOrderId = clientOrderId,
            accountId = accountId,
            instrumentId = instrumentId,
            side = BrokerOrderSide.BUY,
            orderType = if (limitPrice == null) BrokerOrderType.MARKET else BrokerOrderType.LIMIT,
            quantity = BigDecimal("2"),
            limitPrice = limitPrice,
            currency = "USD",
            timeInForce = BrokerTimeInForce.GOOD_TIL_CANCELLED
        )
        val proposal = paperRepository.proposeOrder(
            portfolioId = portfolioId,
            accountId = accountId,
            instrumentId = instrumentId,
            listingId = listingId,
            requestPayload = PaperBrokerStateCodec.encodeRequestPayload(request),
            nowEpochMillis = now,
            proposalId = "proposal-$clientOrderId"
        )
        // The pre-trade gate (#294) already approved this exact payload.
        PreTradeDecisionRepository(database.preTradeDecisionDao()).record(
            PreTradeDecisionRecord(
                proposalId = proposal.id,
                proposalPayloadDigest = PreTradeDecisionRecord.payloadDigest(proposal.requestPayload),
                origin = ProposalOrigin.MANUAL, status = PreTradeDecisionStatus.APPROVED, reasons = emptyList(),
                profileId = "portfolio-$portfolioId", profileVersion = 1, policyVersion = "test",
                evaluatedAtEpochMillis = now, basis = basis
            )
        )
        paperRepository.approveProposal(
            proposalId = proposal.id,
            approver = "test-user",
            nowEpochMillis = now + 1L,
            note = "integration test approval"
        )
        return proposal.id to request
    }

    private fun moveQuote(bid: String, ask: String) = marketData.update(
        listingId, quote().copy(bidPrice = BigDecimal(bid), askPrice = BigDecimal(ask))
    )

    private fun assertRefused(
        denial: MarketDenial,
        proposalId: String,
        request: BrokerOrderRequest,
        runtime: PaperTradingRuntime = runtime()
    ) = runBlocking {
        val session = runtime.sessionFor(portfolioId, accountId, "USD")
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { session.submitApprovedProposal(proposalId, listingId, request) }
        }
        assertEquals(denial, (failure as DecisionDeniedException).marketDenial)
        assertTrue(failure.message, failure.message!!.contains(denial.name))
        assertTrue(paperRepository.ordersForPortfolio(portfolioId).isEmpty())
    }

    /** #246: an approval lapses when the quote moves past the profile's price guard before the order is sent. */
    @Test
    fun anApprovedProposalWhoseQuoteMovedBeyondTheGuardIsNotSubmitted() = runBlocking {
        val (proposalId, request) = approvedMarketProposal()
        moveQuote("10.02", "10.03") // mid 10.025 against 9.995: +30 bps, over the 25 bps guard.
        assertRefused(MarketDenial.PRICE_MOVED, proposalId, request)
    }

    @Test
    fun aSmallQuoteMoveWithinTheGuardStillSubmits() = runBlocking {
        val (proposalId, request) = approvedMarketProposal()
        moveQuote("10.00", "10.01") // mid 10.005 against 9.995: +10 bps.
        val result = runtime().sessionFor(portfolioId, accountId, "USD")
            .submitApprovedProposal(proposalId, listingId, request)
        assertTrue(result is BrokerOrderSubmission.Accepted)
    }

    @Test
    fun anApprovalIsNotSubmittedWhenTheExecutionCostsChanged() = runBlocking {
        val (proposalId, request) = approvedMarketProposal()
        val costlier = PaperTradingRuntime(
            portfolioRepository = portfolioRepository, paperTradingRepository = paperRepository,
            persistence = persistence, marketDataSource = marketData,
            policy = policy.copy(slippageBps = policy.slippageBps.add(BigDecimal.ONE)), nowEpochMillis = { now }
        )
        assertRefused(MarketDenial.COSTS_CHANGED, proposalId, request, costlier)
    }

    /** A decision from before #246 has no quote to compare with: it cannot send an order, it is evaluated again. */
    @Test
    fun anApprovalWithoutAQuoteBasisIsNotSubmittedRegression() = runBlocking {
        val (proposalId, request) = approvedMarketProposal(basis = null)
        assertRefused(MarketDenial.NO_BASIS, proposalId, request)
    }

    /**
     * Regression (CodeRabbit on #295): an approved proposal could reach the broker long after its pre-trade decision
     * expired (a retry, or an approval from before #294). A new submission needs a decision that still authorizes it.
     */
    @Test
    fun anApprovedProposalWhoseDecisionExpiredIsNotSubmittedRegression() = runBlocking {
        val (proposalId, request) = approvedMarketProposal()
        val later = now + AportIqRiskPolicy.DECISION_VALIDITY_MILLIS + 1
        val session = runtime(clock = { later }).sessionFor(portfolioId, accountId, "USD")

        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { session.submitApprovedProposal(proposalId, listingId, request) }
        }

        assertEquals("The latest pre-trade decision does not approve this exact proposal payload", failure.message)
        assertNull((failure as DecisionDeniedException).marketDenial)
        assertTrue(paperRepository.ordersForPortfolio(portfolioId).isEmpty())
    }

    @Test
    fun approvedProposalExecutesAndPersistsFillAndLedgerThenRestoresIdempotently() = runBlocking {
        val (proposalId, request) = approvedMarketProposal()
        val session = runtime().sessionFor(portfolioId, accountId, "USD")

        val result = session.submitApprovedProposal(proposalId, listingId, request)

        assertTrue(result is BrokerOrderSubmission.Accepted)
        val accepted = result as BrokerOrderSubmission.Accepted
        assertEquals(accepted.order.quantity, accepted.order.filledQuantity)
        assertEquals(1, paperRepository.executionsForOrder(accepted.order.brokerOrderId).size)
        assertEquals(2, portfolioRepository.ledgerEventsWithPaper(portfolioId).size)

        // A new runtime simulates process death: Room restores the snapshot,
        // replays the fill idempotently and verifies it against the ledger.
        runtime().sessionFor(portfolioId, accountId, "USD")
        assertEquals(1, paperRepository.executionsForOrder(accepted.order.brokerOrderId).size)
        assertEquals(2, portfolioRepository.ledgerEventsWithPaper(portfolioId).size)
    }

    @Test
    fun restartRecoversFillWhenProcessStopsAfterSnapshotBeforeOrderLedgerSync() = runBlocking {
        val (proposalId, request) = approvedMarketProposal()
        val accountSnapshot = com.aportiq.core.domain.LedgerProjector.projectDetailed(
            portfolioRepository.ledgerEventsWithPaper(portfolioId).map { row ->
                com.aportiq.core.domain.LedgerEvent(
                    type = com.aportiq.core.domain.LedgerType.valueOf(row.type),
                    currency = row.currency,
                    cashAmount = BigDecimal(row.cashAmount),
                    instrumentId = row.instrumentId,
                    quantity = BigDecimal(row.quantity),
                    unitPrice = BigDecimal(row.unitPrice),
                    fee = BigDecimal(row.fee),
                    occurredAtEpochMillis = row.occurredAtEpochMillis,
                    id = row.id,
                    brokerAccountId = row.brokerAccountId,
                    accountAttribution = com.aportiq.core.domain.AccountAttribution.valueOf(row.accountAttribution),
                    listingId = row.listingId
                )
            }
        ).accounts.getValue(accountId)
        val account = portfolioRepository.brokerAccounts(portfolioId).single { it.id == accountId }
        val accountConfig = PaperTradingAccountSeedFactory.create(
            accountId = accountId,
            displayName = account.displayName,
            currency = "USD",
            snapshot = accountSnapshot
        )
        val broker = PaperBroker(
            accounts = listOf(accountConfig),
            marketDataSource = marketData,
            policy = policy,
            now = { now },
            supportedMarkets = setOf("XNAS")
        )
        val submission = broker.submitOrder(request)
        assertTrue(submission is BrokerOrderSubmission.Accepted)
        persistence.persist(portfolioId, accountId, broker, now)

        // Deliberately omit repository.synchronizeOrder to simulate the crash window.
        runtime().sessionFor(portfolioId, accountId, "USD")

        val orders = paperRepository.ordersForPortfolio(portfolioId)
        assertEquals(1, orders.size)
        assertEquals(1, paperRepository.executionsForOrder(orders.single().id).size)
        assertEquals(2, portfolioRepository.ledgerEventsWithPaper(portfolioId).size)
    }

    @Test
    fun runtimeCreatesIndependentSessionsForDifferentBrokerAccounts() = runBlocking {
        val secondAccountId = portfolioRepository.createManualBrokerAccount(
            portfolioId,
            "Second USD paper",
            BrokerAccountMode.PAPER
        ).id
        portfolioRepository.appendEvent(
            LedgerEventEntity(
                id = "second-account-cash",
                portfolioId = portfolioId,
                instrumentId = null,
                type = "DEPOSIT",
                currency = "USD",
                quantity = "0",
                unitPrice = "0",
                fee = "0",
                cashAmount = "500",
                occurredAtEpochMillis = now + 1L,
                brokerAccountId = secondAccountId,
                accountAttribution = "ACCOUNT"
            )
        )
        val activeRuntime = runtime()

        val firstSession = activeRuntime.sessionFor(portfolioId, accountId, "USD")
        val secondSession = activeRuntime.sessionFor(portfolioId, secondAccountId, "USD")

        assertNotSame(firstSession, secondSession)
        Unit
    }

    @Test
    fun quoteFromAnotherListingOfSameInstrumentCannotExecuteApprovedProposal() = runBlocking {
        val (proposalId, request) = approvedMarketProposal()
        marketData.update("listing-xnys", quote().copy(marketId = "XNYS"))
        val session = runtime().sessionFor(portfolioId, accountId, "USD")

        try {
            session.submitApprovedProposal(proposalId, listingId, request)
            throw AssertionError("A quote from another listing must be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: listing identity is checked before the broker is invoked.
        }

        assertTrue(paperRepository.ordersForPortfolio(portfolioId).isEmpty())
        assertEquals(1, portfolioRepository.ledgerEventsWithPaper(portfolioId).size)
    }

    /** #318: a resting order is not processed against a quote of another listing of the same instrument. */
    @Test
    fun pendingOrderIsNotProcessedAgainstQuoteOfAnotherListingRegression() = runBlocking {
        val (proposalId, request) = approvedMarketProposal(limitPrice = BigDecimal("5"))
        val session = runtime().sessionFor(portfolioId, accountId, "USD")
        session.submitApprovedProposal(proposalId, listingId, request)
        val eventsBefore = portfolioRepository.ledgerEventsWithPaper(portfolioId).size
        // The limit is now marketable, but the quote belongs to another listing.
        marketData.update(
            "listing-xnys",
            quote().copy(marketId = "XNYS", askPrice = BigDecimal("4.00"), bidPrice = BigDecimal("3.99"))
        )

        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { session.processPendingOrders() }
        }

        assertEquals("Pending order listing does not match the currently injected quote", failure.message)
        assertEquals(eventsBefore, portfolioRepository.ledgerEventsWithPaper(portfolioId).size)
        assertEquals(0, paperRepository.ordersForPortfolio(portfolioId).count { it.status == "FILLED" })
    }

    @Test
    fun pendingOrdersWithNoCachedQuoteAreLeftUntouched() = runBlocking {
        val (proposalId, request) = approvedMarketProposal(limitPrice = BigDecimal("5"))
        val session = runtime().sessionFor(portfolioId, accountId, "USD")
        session.submitApprovedProposal(proposalId, listingId, request)
        marketData.clear(instrumentId)

        assertTrue(session.processPendingOrders().isEmpty())
    }

    @Test
    fun cachedSessionFailsClosedWhenManualLedgerCashNoLongerMatchesSimulator() = runBlocking {
        val activeRuntime = runtime()
        activeRuntime.sessionFor(portfolioId, accountId, "USD")
        portfolioRepository.appendEvent(
            LedgerEventEntity(
                id = "manual-cash-after-paper-session",
                portfolioId = portfolioId,
                instrumentId = null,
                type = "DEPOSIT",
                currency = "USD",
                quantity = "0",
                unitPrice = "0",
                fee = "0",
                cashAmount = "100",
                occurredAtEpochMillis = now + 1L,
                brokerAccountId = accountId,
                accountAttribution = "ACCOUNT"
            )
        )

        try {
            activeRuntime.sessionFor(portfolioId, accountId, "USD")
            throw AssertionError("Ledger/simulator drift must block paper execution")
        } catch (_: IllegalArgumentException) {
            // Expected: manual ledger mutation is not silently imported into a live paper session.
        }

        // With no orders or fills, no durable simulator state should freeze
        // the account seed. A fresh process can safely rebuild from the ledger.
        runtime().sessionFor(portfolioId, accountId, "USD")
        Unit
    }
}
