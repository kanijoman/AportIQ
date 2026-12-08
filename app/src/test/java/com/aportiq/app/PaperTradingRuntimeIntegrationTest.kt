package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.data.InstrumentEntity
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.ListingEntity
import com.aportiq.core.data.PaperQuoteTarget
import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioRepository
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderSubmission
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.BrokerTimeInForce
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperMarketQuote
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PaperTradingRuntimeIntegrationTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var portfolioRepository: PortfolioRepository
    private lateinit var paperRepository: PaperTradingRepository
    private lateinit var portfolioId: String
    private lateinit var accountId: String
    private lateinit var target: PaperQuoteTarget
    private lateinit var request: BrokerOrderRequest
    private lateinit var quoteSource: MutablePaperMarketDataSource
    private lateinit var policy: PaperExecutionPolicy
    private val now = System.currentTimeMillis()

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        portfolioRepository = PortfolioRepository(database.portfolioDao())
        portfolioRepository.createPortfolio("Paper integration", "USD")
        val portfolio = portfolioRepository.observePortfolios().first().single()
        portfolioId = portfolio.id
        accountId = portfolioRepository.createManualBrokerAccount(portfolioId, "Paper account").id
        database.portfolioDao().insertInstrument(
            InstrumentEntity("instrument-aapl", "AAPL", "Apple", "USD", "EQUITY")
        )
        database.portfolioDao().insertListing(
            ListingEntity(
                id = "listing-aapl",
                instrumentId = "instrument-aapl",
                mic = "XNAS",
                localSymbol = "AAPL",
                tradingCurrency = "USD",
                timezone = "America/New_York",
                calendarId = "XNAS",
                status = "ACTIVE"
            )
        )
        portfolioRepository.appendEvent(
            LedgerEventEntity(
                id = "fund-paper",
                portfolioId = portfolioId,
                instrumentId = null,
                type = "DEPOSIT",
                currency = "USD",
                quantity = "0",
                unitPrice = "0",
                fee = "0",
                cashAmount = "10000",
                occurredAtEpochMillis = now - 10_000L,
                brokerAccountId = accountId,
                accountAttribution = "ACCOUNT"
            )
        )
        paperRepository = PaperTradingRepository(database.portfolioDao())
        target = PaperQuoteTarget(
            listingId = "listing-aapl",
            instrumentId = "instrument-aapl",
            mic = "XNAS",
            tradingCurrency = "USD",
            providerSymbol = "AAPL.US",
            providerExchange = "US",
            timezone = "America/New_York"
        )
        request = BrokerOrderRequest(
            clientOrderId = "client-aapl-1",
            accountId = accountId,
            instrumentId = "instrument-aapl",
            side = BrokerOrderSide.BUY,
            orderType = BrokerOrderType.MARKET,
            quantity = BigDecimal("2"),
            limitPrice = null,
            stopPrice = null,
            currency = "USD",
            timeInForce = BrokerTimeInForce.DAY
        )
        quoteSource = MutablePaperMarketDataSource()
        quoteSource.update(quote())
        policy = PaperExecutionPolicy(
            maxQuoteAgeMillis = 20L * 60L * 1_000L,
            slippageBps = BigDecimal("10"),
            fixedFee = BigDecimal("0.25"),
            proportionalFeeRate = BigDecimal("0.001")
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun quote(
        askPrice: String = "100.10",
        observedAt: Long = now - 1_000L
    ) = PaperMarketQuote(
        instrumentId = "instrument-aapl",
        marketId = "XNAS",
        currency = "USD",
        bidPrice = BigDecimal("99.90"),
        askPrice = BigDecimal(askPrice),
        bidAvailableQuantity = BigDecimal("20"),
        askAvailableQuantity = BigDecimal("20"),
        observedAtEpochMillis = observedAt,
        sessionOpen = true,
        sessionClosesAtEpochMillis = now + 60L * 60L * 1_000L,
        bidObservedAtEpochMillis = observedAt,
        askObservedAtEpochMillis = observedAt,
        source = "EODHD_US_DELAYED"
    )

    private fun runtime() = PaperTradingRuntime(
        portfolioRepository = portfolioRepository,
        paperTradingRepository = paperRepository,
        persistence = PaperBrokerPersistence(paperRepository),
        marketDataSource = quoteSource,
        policy = policy,
        supportedMarkets = setOf("XNAS", "XNYS"),
        nowEpochMillis = { now }
    )

    @Test
    fun quoteMismatchBlocksSubmissionAndRestartReplayDoesNotDuplicateLedger() = runBlocking {
        val requestPayload = PaperBrokerStateCodec.encodeRequestPayload(request)
        paperRepository.proposeOrder(
            portfolioId = portfolioId,
            brokerAccountId = accountId,
            instrumentId = request.instrumentId,
            listingId = target.listingId,
            requestPayload = requestPayload,
            nowEpochMillis = now,
            proposalId = "proposal-aapl-1"
        )
        val approvedPayload = PaperQuoteApprovalCodec.encode(target, quote(), policy)
        paperRepository.approveProposal(
            proposalId = "proposal-aapl-1",
            approver = "local-user",
            nowEpochMillis = now,
            approvedQuotePayload = approvedPayload,
            note = "Quote explicitly reviewed"
        )

        val session = runtime().sessionFor(portfolioId, accountId, "USD")
        quoteSource.update(quote(askPrice = "100.20"))
        try {
            session.submitApprovedProposal("proposal-aapl-1", target, request)
            throw AssertionError("A changed quote must not be submitted")
        } catch (_: IllegalArgumentException) {
            // Expected: repository rejects the changed quote before broker submission.
        }
        assertTrue(paperRepository.ordersForPortfolio(portfolioId).isEmpty())

        quoteSource.update(quote())
        val result = session.submitApprovedProposal("proposal-aapl-1", target, request)
        assertTrue(result is BrokerOrderSubmission.Accepted)
        assertEquals(1, paperRepository.ordersForPortfolio(portfolioId).size)
        assertEquals(1, paperRepository.executionsForPortfolio(portfolioId).size)

        val ledgerBeforeRestart = portfolioRepository.ledgerEvents(portfolioId).map { it.id }.toSet()
        assertTrue(ledgerBeforeRestart.any { it.startsWith("paper-fill-") })

        runtime().sessionFor(portfolioId, accountId, "USD")
        val ledgerAfterRestart = portfolioRepository.ledgerEvents(portfolioId).map { it.id }.toSet()
        assertEquals(ledgerBeforeRestart, ledgerAfterRestart)
        assertEquals(1, paperRepository.ordersForPortfolio(portfolioId).size)
        assertEquals(1, paperRepository.executionsForPortfolio(portfolioId).size)
    }
}
