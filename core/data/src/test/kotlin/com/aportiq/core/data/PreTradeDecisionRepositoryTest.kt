package com.aportiq.core.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.DecisionBasis
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.ProposalOrigin
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #294: every pre-trade decision is kept, bound to its proposal; the latest one is the one that counts. */
@RunWith(RobolectricTestRunner::class)
class PreTradeDecisionRepositoryTest {
    private lateinit var db: PortfolioDatabase
    private lateinit var decisions: PreTradeDecisionRepository

    @Before fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        decisions = PreTradeDecisionRepository(db.preTradeDecisionDao())
        val portfolios = PortfolioRepository(db.portfolioDao())
        portfolios.createPortfolio("Paper", "EUR")
        val portfolioId = portfolios.observePortfolios().first().single().id
        val accountId = portfolios.createManualBrokerAccount(portfolioId, "Paper account", BrokerAccountMode.PAPER).id
        db.portfolioDao().insertInstrument(InstrumentEntity("instrument-1", "ABC", "ABC", "EUR", "EQUITY"))
        db.portfolioDao().insertListing(
            ListingEntity("listing-1", "instrument-1", "XPAR", "ABC", "EUR", "Europe/Paris", "XPAR", "ACTIVE")
        )
        PaperTradingRepository(db.portfolioDao(), db.preTradeDecisionDao(), db.transactionRunner())
            .proposeOrder(portfolioId, accountId, "instrument-1", "listing-1", "request-v1", 1L, "proposal-1")
    }

    @After fun tearDown() = db.close()

    private fun rejected(reason: PreTradeRejectionReason, at: Long, proposalId: String = "proposal-1") =
        PreTradeDecisionRecord.rejectedWithoutEvaluation(
            proposalId, PreTradeDecisionRecord.payloadDigest("request-v1"), ProposalOrigin.MANUAL, reason, at
        )

    @Test fun keepsEveryDecisionAndReturnsTheLatestWithItsReasons() = runBlocking<Unit> {
        assertNull(decisions.latestFor("proposal-1"))
        decisions.record(rejected(PreTradeRejectionReason.RISK_PROFILE_MISSING, at = 10L))
        decisions.record(rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE, at = 10L))

        val latest = requireNotNull(decisions.latestFor("proposal-1"))
        assertEquals(listOf(PreTradeRejectionReason.KILL_SWITCH_ACTIVE), latest.reasons)
        assertEquals(AportIqRiskPolicy.VERSION, latest.policyVersion)
        assertEquals(2, decisions.historyFor("proposal-1").size)
    }

    @Test fun aDecisionForAnUnknownProposalIsNotStored() = runBlocking<Unit> {
        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { decisions.record(rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE, 10L, "missing")) }
        }
    }

    private val basis = DecisionBasis(
        bidPrice = BigDecimal("99.90"), askPrice = BigDecimal("100.10"), quoteObservedAtEpochMillis = 7L,
        quoteSourceId = "EODHD", maxPriceDeviationBps = BigDecimal("25"),
        costs = PaperExecutionPolicy(60_000L, BigDecimal("10"), BigDecimal("1.50"), BigDecimal("0.001"))
    )

    /** #246: the quote and costs a decision rested on come back exactly, scale included. */
    @Test fun theQuoteBasisOfADecisionIsStoredAndReadBackExactly() = runBlocking<Unit> {
        val record = PreTradeDecisionRecord(
            "proposal-1", PreTradeDecisionRecord.payloadDigest("request-v1"), ProposalOrigin.MANUAL,
            PreTradeDecisionStatus.APPROVED, emptyList(), "profile", 1, AportIqRiskPolicy.VERSION, 10L, basis
        )
        decisions.record(record)
        decisions.record(rejected(PreTradeRejectionReason.KILL_SWITCH_ACTIVE, at = 11L, proposalId = "proposal-1"))

        val history = decisions.historyFor("proposal-1")
        assertEquals(record, history[0])
        assertEquals("1.50", history[0].basis?.costs?.fixedFee?.toPlainString())
        assertNull(history[1].basis)
    }
}
