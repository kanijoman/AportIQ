package com.aportiq.app

import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.MarketPriceObservationRepository
import com.aportiq.core.data.PaperOrderProposalEntity
import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.data.PortfolioRepository
import com.aportiq.core.data.PortfolioValuationSnapshotDao
import com.aportiq.core.data.toDomain
import com.aportiq.core.domain.AverageDailyTradedValue
import com.aportiq.core.domain.BrokerOrder
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderStatus
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperOrderReservations
import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PortfolioPerformanceCalculator
import com.aportiq.core.domain.PortfolioPerformanceSnapshot
import com.aportiq.core.domain.PreTradeAccountHoldings
import com.aportiq.core.domain.PreTradeInputsUnavailable
import com.aportiq.core.domain.PreTradeOrderInput
import com.aportiq.core.domain.PreTradeQuote
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.PreTradeStateInputs
import com.aportiq.core.domain.ProposedOrderSide
import com.aportiq.core.domain.VerifiedAssetClassification
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

/** What the gate needs besides the risk profile: the builder inputs and the proposed instrument's verified class. */
data class PreTradeReading(
    val stateInputs: PreTradeStateInputs,
    val classification: VerifiedAssetClassification?
)

/**
 * Reads the evaluator inputs for one paper proposal from Room and the paper quote (#288), point in time at the
 * evaluation instant. A missing valuation or FX rate throws [PreTradeInputsUnavailable]; it never substitutes a value.
 */
class PreTradeInputsReader(
    private val portfolios: PortfolioRepository,
    private val paperTrading: PaperTradingRepository,
    private val snapshots: PortfolioValuationSnapshotDao,
    private val marketPrices: MarketPriceObservationRepository,
    private val fxObservations: FxObservationRepository,
    private val costs: PaperExecutionPolicy
) : PortfolioValuationSource {
    private companion object {
        const val MARKET_SOURCE = "EODHD"
        const val DAY_MILLIS = 86_400_000L
        /** Enough calendar days to hold the 20 sessions of the average daily traded value. */
        const val TRADED_VALUE_LOOKBACK_MILLIS = 45 * DAY_MILLIS
        val closedStatuses = setOf(
            BrokerOrderStatus.FILLED, BrokerOrderStatus.CANCELLED, BrokerOrderStatus.REJECTED, BrokerOrderStatus.EXPIRED
        ).map { it.name }.toSet()
    }

    @Suppress("LongParameterList") // Each argument is one independent input of the evaluation.
    suspend fun read(
        proposal: PaperOrderProposalEntity,
        request: BrokerOrderRequest,
        quote: PaperMarketQuote,
        killSwitchActive: Boolean,
        orderWindowMillis: Long,
        atEpochMillis: Long
    ): PreTradeReading {
        val portfolio = requireNotNull(portfolios.portfolio(proposal.portfolioId)) { "Unknown portfolio" }
        val events = eventsAsOf(portfolios.ledgerEvents(proposal.portfolioId), atEpochMillis)
        val paperEvents = eventsAsOf(portfolios.ledgerEventsWithPaper(proposal.portfolioId), atEpochMillis)
        val fx = fxObservations.observationsReceivedBy(atEpochMillis)
        val valuation = valuation(events, portfolio.baseCurrency, fx, atEpochMillis)
        val fxRate = unavailableAs(PreTradeRejectionReason.INVALID_MARKET_DATA) {
            PortfolioPerformanceCalculator.valuationRate(
                request.currency, portfolio.baseCurrency, atEpochMillis,
                PortfolioRiskSnapshotCapture.MAX_DATA_AGE_MILLIS, fx
            )
        }
        val classifications = (valuation.positionExposuresBase.map { it.instrumentId } + proposal.instrumentId)
            .distinct()
            .mapNotNull { portfolios.assetClassificationAsOf(it, atEpochMillis, atEpochMillis) }
        val inputs = PreTradeStateInputs(
            portfolioId = proposal.portfolioId,
            order = orderInput(proposal, request, quote, fxRate),
            costs = costs,
            valuation = valuation,
            holdings = holdings(paperEvents, proposal, request.currency, openOrders(proposal)),
            assetClasses = classifications.associate { it.instrumentId to it.assetClass },
            history = snapshots.getHistory(proposal.portfolioId).map { it.toDomain() },
            quote = PreTradeQuote(quote.bidPrice, quote.askPrice, quote.observedAtEpochMillis, MARKET_SOURCE),
            averageDailyTradedValue = tradedValue(proposal, request, fxRate, atEpochMillis),
            duplicateOpenOrderExists = openOrderExists(proposal),
            ordersInWindow = paperTrading.ordersForPortfolio(proposal.portfolioId)
                .count { it.createdAtEpochMillis in (atEpochMillis - orderWindowMillis + 1)..atEpochMillis },
            killSwitchActive = killSwitchActive,
            marketOpen = quote.sessionOpen && atEpochMillis < quote.sessionClosesAtEpochMillis,
            evaluatedAtEpochMillis = atEpochMillis
        )
        return PreTradeReading(inputs, classifications.firstOrNull { it.instrumentId == proposal.instrumentId })
    }

    /** The valuation the gate would use at [atEpochMillis]; null (never a guess) when it cannot be established. */
    override suspend fun valuationOrNull(
        portfolioId: String,
        baseCurrency: String,
        fx: List<FxObservation>,
        atEpochMillis: Long
    ): PortfolioPerformanceSnapshot? = try {
        valuation(eventsAsOf(portfolios.ledgerEvents(portfolioId), atEpochMillis), baseCurrency, fx, atEpochMillis)
    } catch (_: PreTradeInputsUnavailable) {
        null
    }

    private suspend fun valuation(
        events: List<LedgerEvent>,
        baseCurrency: String,
        fx: List<FxObservation>,
        atEpochMillis: Long
    ): PortfolioPerformanceSnapshot = unavailableAs(PreTradeRejectionReason.INVALID_PORTFOLIO_VALUATION) {
        PortfolioPerformanceCalculator.calculate(
            events = events,
            marketPrices = marketPrices.observationsAsOf(
                MARKET_SOURCE, atEpochMillis, PortfolioRiskSnapshotCapture.MAX_DATA_AGE_MILLIS
            ),
            fxObservations = fx,
            baseCurrency = baseCurrency,
            valuationAtEpochMillis = atEpochMillis,
            maxDataAgeMillis = PortfolioRiskSnapshotCapture.MAX_DATA_AGE_MILLIS
        )
    }

    /** Market orders are priced at the side they would execute against: the ask to buy, the bid to sell. */
    private fun orderInput(
        proposal: PaperOrderProposalEntity,
        request: BrokerOrderRequest,
        quote: PaperMarketQuote,
        fxRate: BigDecimal
    ) = PreTradeOrderInput(
        proposalId = proposal.id,
        instrumentId = proposal.instrumentId,
        listingId = proposal.listingId,
        side = if (request.side == BrokerOrderSide.BUY) ProposedOrderSide.BUY else ProposedOrderSide.SELL,
        quantity = request.quantity,
        price = when {
            request.orderType == BrokerOrderType.LIMIT -> requireNotNull(request.limitPrice)
            request.side == BrokerOrderSide.BUY -> quote.askPrice
            else -> quote.bidPrice
        },
        currency = request.currency,
        fxRateToBaseCurrency = fxRate
    )

    /**
     * One cut-off for valuation and holdings: nothing dated after the evaluation instant counts.
     * #202: equity and loss history come from the real portfolio (the limit is measured against real capital as a
     * rehearsal); what is held, and so what can be sold, comes from the PAPER account of the proposal. Holdings
     * project the whole ledger and pick the account afterwards, so both legs of a transfer stay together.
     */
    private fun eventsAsOf(rows: List<LedgerEventEntity>, atEpochMillis: Long) =
        rows.map { it.toDomain() }.filter { it.occurredAtEpochMillis <= atEpochMillis }

    /**
     * Cash and units of the proposal's own paper account, from its ledger, net of what its open orders hold back
     * (#319): the simulator refuses an order that needs reserved balance, so the gate must not count it as free.
     */
    private fun holdings(
        events: List<LedgerEvent>,
        proposal: PaperOrderProposalEntity,
        currency: String,
        openOrders: List<BrokerOrder>
    ) = LedgerProjector.projectDetailed(events).accounts[proposal.brokerAccountId].let { account ->
        val cash = account?.cashByCurrency?.get(currency) ?: BigDecimal.ZERO
        val held = account?.positions?.values
            ?.filter { it.instrumentId == proposal.instrumentId }
            ?.fold(BigDecimal.ZERO) { sum, position -> sum.add(position.quantity) } ?: BigDecimal.ZERO
        PreTradeAccountHoldings(
            cashInOrderCurrency = cash.subtract(PaperOrderReservations.buyCash(openOrders, costs, currency))
                .max(BigDecimal.ZERO),
            instrumentQuantity = held.subtract(PaperOrderReservations.sellQuantity(openOrders, proposal.instrumentId))
                .max(BigDecimal.ZERO)
        )
    }

    private suspend fun tradedValue(
        proposal: PaperOrderProposalEntity,
        request: BrokerOrderRequest,
        fxRate: BigDecimal,
        atEpochMillis: Long
    ) = listingZone(proposal)?.let { zone ->
        AverageDailyTradedValue.calculate(
            marketPrices.historyAsOf(
                MARKET_SOURCE, proposal.instrumentId, proposal.listingId, request.currency,
                atEpochMillis - TRADED_VALUE_LOOKBACK_MILLIS, atEpochMillis
            ),
            proposal.instrumentId, proposal.listingId, request.currency, atEpochMillis, fxRate, zone
        )
    }

    /** Zone of the listing, which dates its sessions; unknown or invalid leaves no traded value (the gate rejects). */
    private suspend fun listingZone(proposal: PaperOrderProposalEntity): ZoneId? =
        portfolios.listingsForInstrument(proposal.instrumentId).singleOrNull { it.id == proposal.listingId }
            ?.let {
                try {
                    ZoneId.of(it.timezone)
                } catch (_: DateTimeException) {
                    null
                }
            }

    /** Open orders of the proposal's paper account, whatever their listing. */
    private suspend fun openOrders(proposal: PaperOrderProposalEntity): List<BrokerOrder> =
        paperTrading.ordersForPortfolio(proposal.portfolioId)
            .filter { it.brokerAccountId == proposal.brokerAccountId && it.status !in closedStatuses }
            .map { PaperBrokerStateCodec.decodeOrderPayload(it.orderPayload) }

    /** Any order of the same listing still open (or of unknown status) counts as a duplicate. */
    private suspend fun openOrderExists(proposal: PaperOrderProposalEntity): Boolean {
        val listingByProposal = paperTrading.proposalsForPortfolio(proposal.portfolioId)
            .associate { it.id to it.listingId }
        return paperTrading.ordersForPortfolio(proposal.portfolioId).any { order ->
            listingByProposal[order.proposalId] == proposal.listingId && order.status !in closedStatuses
        }
    }

    private suspend fun <T> unavailableAs(reason: PreTradeRejectionReason, block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: IllegalArgumentException) {
        throw PreTradeInputsUnavailable(reason, failure.message.orEmpty(), failure)
    }
}
