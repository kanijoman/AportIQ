package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.data.BrokerAccountMode
import com.aportiq.core.data.AssetClassificationEntity
import com.aportiq.core.data.FxObservationDatabase
import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.InstrumentEntity
import com.aportiq.core.data.KillSwitchRepository
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.ListingEntity
import com.aportiq.core.data.MarketPriceObservationDatabase
import com.aportiq.core.data.MarketPriceObservationRepository
import com.aportiq.core.data.PaperOrderProposalEntity
import com.aportiq.core.data.PaperOrderRecordEntity
import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.data.transactionRunner
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioEntity
import com.aportiq.core.data.PortfolioRepository
import com.aportiq.core.data.PreTradeDecisionRepository
import com.aportiq.core.data.RiskProfileRepository
import com.aportiq.core.domain.ASSET_CLASS_TAXONOMY_VERSION
import com.aportiq.core.domain.AssetClass
import com.aportiq.core.domain.BrokerOrder
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderStatus
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.BrokerTimeInForce
import com.aportiq.core.domain.ClassificationVerificationMethod
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.VerifiedAssetClassification
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class PaperProposalRiskGateTestApplication : Application()

/**
 * #288: a paper proposal is evaluated against real data before approval, and the decision is recorded even when no
 * evaluation is possible. Scenario: a EUR portfolio whose paper account holds 20 000 USD (1 EUR = 1.25 USD).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = PaperProposalRiskGateTestApplication::class)
class PaperProposalRiskGateTest {
    private val day = 86_400_000L
    private val at = 1_796_702_400_000L
    private lateinit var portfolioDb: PortfolioDatabase
    private lateinit var marketDb: MarketPriceObservationDatabase
    private lateinit var fxDb: FxObservationDatabase
    private lateinit var portfolios: PortfolioRepository
    private lateinit var paper: PaperTradingRepository
    private lateinit var decisions: PreTradeDecisionRepository
    private lateinit var accountId: String

    @Before fun setUp() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        portfolioDb = Room.inMemoryDatabaseBuilder(context, PortfolioDatabase::class.java)
            .allowMainThreadQueries().build()
        marketDb = Room.inMemoryDatabaseBuilder(context, MarketPriceObservationDatabase::class.java)
            .allowMainThreadQueries().build()
        fxDb = Room.inMemoryDatabaseBuilder(context, FxObservationDatabase::class.java).allowMainThreadQueries().build()
        portfolios = PortfolioRepository(portfolioDb.portfolioDao())
        paper = PaperTradingRepository(
            portfolioDb.portfolioDao(), portfolioDb.preTradeDecisionDao(), portfolioDb.transactionRunner()
        )
        decisions = PreTradeDecisionRepository(portfolioDb.preTradeDecisionDao())

        val dao = portfolioDb.portfolioDao()
        dao.insertPortfolio(PortfolioEntity("p1", "Cartera", "EUR", 1L))
        accountId = portfolios.createManualBrokerAccount("p1", "Paper", BrokerAccountMode.PAPER).id
        dao.insertInstrument(InstrumentEntity("ABC", "ABC", "ABC Corp", "USD", "EQUITY"))
        dao.insertListing(
            ListingEntity("listing-xnas", "ABC", "XNAS", "ABC", "USD", "America/New_York", "XNYS", "ACTIVE")
        )
        dao.insertVerifiedAssetClassification(
            AssetClassificationEntity.fromDomain(
                "classification-1",
                VerifiedAssetClassification(
                    instrumentId = "ABC", assetClass = AssetClass.EQUITY,
                    taxonomyVersion = ASSET_CLASS_TAXONOMY_VERSION,
                    sourceId = "USER_CONFIRMATION", verifiedAtEpochMillis = at - 10 * day,
                    verificationMethod = ClassificationVerificationMethod.USER_CONFIRMED
                )
            )
        )
        portfolios.appendEvent(
            LedgerEventEntity(
                id = "deposit-1", portfolioId = "p1", instrumentId = null, type = "DEPOSIT", currency = "USD",
                quantity = "0", unitPrice = "0", fee = "0", cashAmount = "20000", occurredAtEpochMillis = at - 3 * day,
                brokerAccountId = accountId, accountAttribution = "ACCOUNT"
            )
        )
        // Equity is the real portfolio's: the same capital sits in a real account, apart from the paper book (#202).
        val realAccountId = portfolios.createManualBrokerAccount("p1", "Real").id
        portfolios.appendEvent(
            LedgerEventEntity(
                id = "real-deposit", portfolioId = "p1", instrumentId = null, type = "DEPOSIT", currency = "USD",
                quantity = "0", unitPrice = "0", fee = "0", cashAmount = "20000", occurredAtEpochMillis = at - 3 * day,
                brokerAccountId = realAccountId, accountAttribution = "ACCOUNT"
            )
        )
        // The deposit converts at its own time (an earlier rate); the valuation, at the latest one.
        FxObservationRepository(fxDb.fxObservationDao()).save(
            listOf(4, 2).map { daysAgo ->
                val observedAt = at - daysAgo * day
                FxObservation("EUR", "USD", BigDecimal("1.25"), observedAt, "ECB", receivedAtEpochMillis = observedAt)
            }
        )
        // Weekday sessions of the last five weeks, each trading 100 × 100 000 = 10 M USD: 8 M EUR of average daily
        // traded value. Weekends have no session (#322).
        MarketPriceObservationRepository(marketDb.marketPriceObservationDao()).save(
            (1..34).filter { k ->
                val weekday = java.time.Instant.ofEpochMilli(at - k * day - 2 * 3_600_000L)
                    .atZone(java.time.ZoneId.of("America/New_York")).dayOfWeek
                weekday != java.time.DayOfWeek.SATURDAY && weekday != java.time.DayOfWeek.SUNDAY
            }.map { k ->
                val observedAt = at - k * day - 2 * 3_600_000L
                MarketPriceObservation(
                    instrumentId = "ABC", currency = "USD", price = BigDecimal("100"),
                    observedAtEpochMillis = observedAt,
                    source = "EODHD", basis = MarketPriceBasis.RAW, receivedAtEpochMillis = observedAt + 3_600_000L,
                    listingId = "listing-xnas", volume = BigDecimal("100000")
                )
            }
        )
    }

    @After fun tearDown() {
        portfolioDb.close()
        marketDb.close()
        fxDb.close()
    }

    private suspend fun captureYesterdaysSnapshot() = PortfolioRiskSnapshotCapture(
        portfolios = portfolioDb.portfolioDao(),
        snapshots = portfolioDb.portfolioValuationSnapshotDao(),
        marketPrices = MarketPriceObservationRepository(marketDb.marketPriceObservationDao()),
        fxObservations = FxObservationRepository(fxDb.fxObservationDao()),
        now = { at - day }
    ).captureAll().also { assertEquals(it.incompleteReasons.toString(), 1, it.captured) }

    private suspend fun saveProfileAtTheCeilings() =
        RiskProfileRepository(portfolioDb.riskProfileDao())
            .save(RiskProfileForm.toProfile("p1", "EUR", RiskProfileForm.initial(null)), at - day)

    private suspend fun buyProposal(
        quantity: String = "10",
        proposalId: String = "proposal-1"
    ): PaperOrderProposalEntity {
        val request = BrokerOrderRequest(
            clientOrderId = "client-$proposalId", accountId = accountId, instrumentId = "ABC",
            side = BrokerOrderSide.BUY, orderType = BrokerOrderType.MARKET, quantity = BigDecimal(quantity),
            limitPrice = null, currency = "USD", timeInForce = BrokerTimeInForce.GOOD_TIL_CANCELLED
        )
        return paper.proposeOrder(
            "p1", accountId, "ABC", "listing-xnas", PaperBrokerStateCodec.encodeRequestPayload(request), at - 60_000L,
            proposalId
        )
    }

    private val quote = PaperMarketQuote(
        instrumentId = "ABC", marketId = "XNAS", currency = "USD", bidPrice = BigDecimal("99.95"),
        askPrice = BigDecimal("100.05"), bidAvailableQuantity = BigDecimal("1000"),
        askAvailableQuantity = BigDecimal("1000"), observedAtEpochMillis = at - 15 * 60_000L, sessionOpen = true,
        sessionClosesAtEpochMillis = at + 3_600_000L
    )

    private fun gate() = PaperProposalRiskGate(
        reader = PreTradeInputsReader(
            portfolios = portfolios,
            paperTrading = paper,
            snapshots = portfolioDb.portfolioValuationSnapshotDao(),
            marketPrices = MarketPriceObservationRepository(marketDb.marketPriceObservationDao()),
            fxObservations = FxObservationRepository(fxDb.fxObservationDao()),
            costs = PaperExecutionPolicy(20 * 60_000L, BigDecimal("10"), BigDecimal.ZERO, BigDecimal("0.001"))
        ),
        riskProfiles = RiskProfileRepository(portfolioDb.riskProfileDao()),
        killSwitch = KillSwitchRepository(portfolioDb.killSwitchDao()),
        decisions = decisions,
        now = { at }
    )

    @Test fun aProposalWithinEveryLimitIsApprovedRecordedAndCanThenBeApprovedByTheUser() = runBlocking<Unit> {
        captureYesterdaysSnapshot()
        saveProfileAtTheCeilings()
        val proposal = buyProposal()

        val decision = gate().evaluate(proposal, quote)

        assertEquals("rejected for ${decision.reasons}", PreTradeDecisionStatus.APPROVED, decision.status)
        assertEquals(decision, decisions.latestFor("proposal-1"))
        assertEquals("portfolio-p1", decision.profileId)
        assertEquals("APPROVED", paper.approveProposal("proposal-1", "local-user", at + 1).status)
    }

    /** #246: the decision keeps the quote it judged, the profile's price guard and the costs it assumed. */
    @Test fun theApprovedDecisionRecordsTheQuoteTheGuardAndTheCostsItRestedOn() = runBlocking<Unit> {
        captureYesterdaysSnapshot()
        saveProfileAtTheCeilings()

        val basis = requireNotNull(gate().evaluate(buyProposal(), quote).basis)

        assertEquals(0, BigDecimal("99.95").compareTo(basis.bidPrice))
        assertEquals(0, BigDecimal("100.05").compareTo(basis.askPrice))
        assertEquals(quote.observedAtEpochMillis, basis.quoteObservedAtEpochMillis)
        assertEquals("EODHD", basis.quoteSourceId)
        assertEquals(
            PaperExecutionPolicy(20 * 60_000L, BigDecimal("10"), BigDecimal.ZERO, BigDecimal("0.001")), basis.costs
        )
        assertEquals(
            0, RiskProfileForm.toProfile("p1", "EUR", RiskProfileForm.initial(null)).maxPriceDeviationBps
                .compareTo(basis.maxPriceDeviationBps)
        )
    }

    /**
     * #319: cash held by an open BUY order on another instrument is not free: the simulator would refuse the new order,
     * so the gate must not approve it.
     */
    @Test fun cashReservedByAnOpenOrderOnAnotherInstrumentIsNotAvailableRegression() = runBlocking<Unit> {
        val dao = portfolioDb.portfolioDao()
        dao.insertInstrument(InstrumentEntity("XYZ", "XYZ", "XYZ Corp", "USD", "EQUITY"))
        dao.insertListing(
            ListingEntity("listing-xyz", "XYZ", "XNAS", "XYZ", "USD", "America/New_York", "XNYS", "ACTIVE")
        )
        captureYesterdaysSnapshot()
        saveProfileAtTheCeilings()
        val other = paper.proposeOrder(
            "p1", accountId, "XYZ", "listing-xyz",
            PaperBrokerStateCodec.encodeRequestPayload(
                BrokerOrderRequest(
                    "client-xyz", accountId, "XYZ", BrokerOrderSide.BUY, BrokerOrderType.LIMIT, BigDecimal("195"),
                    BigDecimal("100"), null, "USD", BrokerTimeInForce.GOOD_TIL_CANCELLED
                )
            ),
            at - 120_000L, "proposal-xyz"
        )
        // 195 x 100 + 0.1 % fee = 19 519.50 of the 20 000 USD stay reserved; 480.50 is free.
        val open = BrokerOrder(
            "paper-order-1", "client-xyz", accountId, "XYZ", BrokerOrderSide.BUY, BrokerOrderType.LIMIT,
            BigDecimal("195"), BigDecimal.ZERO, BigDecimal("100"), null, "USD",
            BrokerTimeInForce.GOOD_TIL_CANCELLED, BrokerOrderStatus.ACCEPTED, at - 90_000L, at - 90_000L
        )
        dao.insertPaperOrder(
            PaperOrderRecordEntity(
                "paper-order-1", other.id, "p1", accountId, "client-xyz",
                PaperBrokerStateCodec.encodeOrderPayload(open), "ACCEPTED", at - 90_000L, at - 90_000L
            )
        )

        val decision = gate().evaluate(buyProposal(), quote)

        assertEquals(PreTradeDecisionStatus.REJECTED, decision.status)
        assertTrue(decision.reasons.toString(), PreTradeRejectionReason.INSUFFICIENT_CASH in decision.reasons)
    }

    /** CodeRabbit on #309: holdings read one leg of a transfer between two PAPER accounts and the projector threw. */
    @Test fun aTransferBetweenPaperAccountsStillGetsADecisionRegression() = runBlocking<Unit> {
        val other = portfolios.createManualBrokerAccount("p1", "Paper 2", BrokerAccountMode.PAPER)
        fun leg(id: String, type: String, account: String, amount: String) = LedgerEventEntity(
            id = id, portfolioId = "p1", instrumentId = null, type = type, currency = "USD", quantity = "0",
            unitPrice = "0", fee = "0", cashAmount = amount, occurredAtEpochMillis = at - 2 * day,
            brokerAccountId = account, accountAttribution = "ACCOUNT", transferId = "transfer-1"
        )
        portfolios.appendTransfer(
            leg("transfer-out", "TRANSFER_OUT", accountId, "-1000"), leg("transfer-in", "TRANSFER_IN", other.id, "1000")
        )
        captureYesterdaysSnapshot()
        saveProfileAtTheCeilings()

        val decision = gate().evaluate(buyProposal(), quote)

        assertEquals(decision, decisions.latestFor("proposal-1"))
    }

    @Test fun withoutAnActiveProfileTheRejectionIsRecorded() = runBlocking<Unit> {
        captureYesterdaysSnapshot()
        val decision = gate().evaluate(buyProposal(), quote)
        assertEquals(listOf(PreTradeRejectionReason.RISK_PROFILE_MISSING), decision.reasons)
        assertEquals(decision, decisions.latestFor("proposal-1"))
    }

    @Test fun theKillSwitchRejectsAnOtherwiseValidProposal() = runBlocking<Unit> {
        captureYesterdaysSnapshot()
        saveProfileAtTheCeilings()
        KillSwitchRepository(portfolioDb.killSwitchDao()).set(active = true, changedAtEpochMillis = at - 1, note = null)
        assertEquals(listOf(PreTradeRejectionReason.KILL_SWITCH_ACTIVE), gate().evaluate(buyProposal(), quote).reasons)
    }

    /**
     * Regression (CodeRabbit on #295): the valuation stopped at the evaluation instant but the account holdings did
     * not, so a deposit dated later paid for a buy the account cannot afford now (250 × 100.05 > 20 000 USD).
     */
    @Test fun aDepositDatedAfterTheEvaluationDoesNotPayForTheOrderRegression() = runBlocking<Unit> {
        captureYesterdaysSnapshot()
        saveProfileAtTheCeilings()
        portfolios.appendEvent(
            LedgerEventEntity(
                id = "deposit-later", portfolioId = "p1", instrumentId = null, type = "DEPOSIT", currency = "USD",
                quantity = "0", unitPrice = "0", fee = "0", cashAmount = "100000", occurredAtEpochMillis = at + day,
                brokerAccountId = accountId, accountAttribution = "ACCOUNT"
            )
        )

        val decision = gate().evaluate(buyProposal(quantity = "250"), quote)

        assertTrue("reasons ${decision.reasons}", PreTradeRejectionReason.INSUFFICIENT_CASH in decision.reasons)
    }

    /** Regression (CodeRabbit on #295): an undecodable payload threw before any decision was recorded. */
    @Test fun anUndecodablePayloadIsRecordedAsAnInvalidProposalRegression() = runBlocking<Unit> {
        captureYesterdaysSnapshot()
        saveProfileAtTheCeilings()
        val proposal = paper.proposeOrder("p1", accountId, "ABC", "listing-xnas", "not-a-request", at, "proposal-1")

        val decision = gate().evaluate(proposal, quote)

        assertEquals(listOf(PreTradeRejectionReason.INVALID_PROPOSAL), decision.reasons)
        assertEquals(decision, decisions.latestFor("proposal-1"))
    }

    /**
     * Regression (CodeRabbit on #295): two approvals evaluated at once could both read the exposure before either
     * order existed. The second evaluation now waits until the first approval has run its follow-up (approve + submit).
     */
    @Test fun aSecondEvaluationWaitsForTheFirstApprovalToFinishRegression() = runBlocking<Unit> {
        captureYesterdaysSnapshot()
        saveProfileAtTheCeilings()
        val first = buyProposal(proposalId = "proposal-1")
        val second = buyProposal(proposalId = "proposal-2")
        val gate = gate()
        val firstIsSubmitting = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()

        val firstJob = launch {
            gate.evaluateThen(first, quote) {
                firstIsSubmitting.complete(Unit)
                releaseFirst.await()
            }
        }
        firstIsSubmitting.await()
        val secondJob = launch { gate.evaluateThen(second, quote) {} }
        delay(500L)

        assertEquals(null, decisions.latestFor("proposal-2"))
        releaseFirst.complete(Unit)
        firstJob.join()
        secondJob.join()
        assertEquals(PreTradeDecisionStatus.APPROVED, decisions.latestFor("proposal-2")?.status)
    }

    @Test fun withoutYesterdaysSnapshotOrAQuoteNothingIsEvaluated() = runBlocking<Unit> {
        saveProfileAtTheCeilings()
        val proposal = buyProposal()
        assertEquals(listOf(PreTradeRejectionReason.RISK_HISTORY_MISSING), gate().evaluate(proposal, quote).reasons)
        assertEquals(listOf(PreTradeRejectionReason.INVALID_MARKET_DATA), gate().evaluate(proposal, null).reasons)
    }
}
