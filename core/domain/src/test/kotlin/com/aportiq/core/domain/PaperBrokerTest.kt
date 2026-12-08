package com.aportiq.core.domain

import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PaperBrokerTest {
    private fun d(value: String) = BigDecimal(value)

    private class MutableQuotes(var quote: PaperMarketQuote?) : PaperMarketDataSource {
        override fun quoteFor(instrumentId: String): PaperMarketQuote? =
            quote?.takeIf { it.instrumentId == instrumentId }
    }

    private fun quote(
        bid: String = "99",
        ask: String = "100",
        bidLiquidity: String = "10",
        askLiquidity: String = "10",
        observedAt: Long = 900L,
        open: Boolean = true,
        marketId: String = "XETR"
    ) = PaperMarketQuote(
        instrumentId = "instrument-1",
        marketId = marketId,
        currency = "EUR",
        bidPrice = d(bid),
        askPrice = d(ask),
        bidAvailableQuantity = d(bidLiquidity),
        askAvailableQuantity = d(askLiquidity),
        observedAtEpochMillis = observedAt,
        sessionOpen = open,
        sessionClosesAtEpochMillis = 5_000L
    )

    private fun broker(
        quote: PaperMarketQuote? = quote(),
        cash: String = "10000",
        positions: List<PaperPositionSeed> = emptyList(),
        restoredState: PaperBrokerStateSnapshot? = null
    ): Pair<PaperBroker, MutableQuotes> {
        val source = MutableQuotes(quote)
        val paper = PaperBroker(
            accounts = listOf(
                PaperBrokerAccountConfig(
                    accountId = "paper-1",
                    displayName = "Paper EUR",
                    currency = "EUR",
                    initialCash = d(cash),
                    initialPositions = positions
                )
            ),
            marketDataSource = source,
            policy = PaperExecutionPolicy(
                maxQuoteAgeMillis = 500L,
                slippageBps = d("10"),
                fixedFee = d("0.50"),
                proportionalFeeRate = d("0.001")
            ),
            now = { 1_000L },
            supportedMarkets = setOf("XETR"),
            restoredState = restoredState
        )
        return paper to source
    }

    private fun order(
        id: String = "client-1",
        side: BrokerOrderSide = BrokerOrderSide.BUY,
        type: BrokerOrderType = BrokerOrderType.MARKET,
        quantity: String = "2",
        limit: String? = null,
        stop: String? = null,
        tif: BrokerTimeInForce = BrokerTimeInForce.DAY
    ) = BrokerOrderRequest(
        clientOrderId = id,
        accountId = "paper-1",
        instrumentId = "instrument-1",
        side = side,
        orderType = type,
        quantity = d(quantity),
        limitPrice = limit?.let(::d),
        stopPrice = stop?.let(::d),
        currency = "EUR",
        timeInForce = tif
    )

    @Test
    fun capabilitiesExplicitlyGuaranteePaperOnlyAndNoLiveTrading() = runBlocking {
        val (paper) = broker()
        val capabilities = paper.capabilities()

        assertTrue(capabilities.paperTrading)
        assertFalse(capabilities.liveTrading)
        assertTrue(capabilities.supportsMarketOrders)
        assertTrue(capabilities.supportsLimitOrders)
        assertFalse(capabilities.supportsStopOrders)
        assertTrue(capabilities.supportsFractionalQuantity)
    }

    @Test
    fun marketBuyUsesAskPlusConfiguredSlippageAndRecordsFeeAndPosition() = runBlocking {
        val (paper) = broker()
        val accepted = paper.submitOrder(order()) as BrokerOrderSubmission.Accepted

        assertEquals(BrokerOrderStatus.FILLED, accepted.order.status)
        assertEquals(0, accepted.order.filledQuantity.compareTo(d("2")))
        val execution = paper.listExecutions("paper-1").single()
        assertEquals(0, execution.price.compareTo(d("100.100")))
        assertEquals(0, execution.fee.compareTo(d("0.700200")))
        val snapshot = paper.getAccountSnapshot("paper-1")
        assertEquals(0, snapshot.balances.single().cash.compareTo(d("9799.099800")))
        assertEquals(0, snapshot.positions.single().quantity.compareTo(d("2")))
        assertEquals(0, snapshot.positions.single().averageEntryPrice.compareTo(d("100.100")))
    }

    @Test
    fun limitOrderWaitsUntilMarketCrossesAndThenFillsAtImprovedPrice() = runBlocking {
        val (paper, quotes) = broker(quote(ask = "100"))
        val accepted = paper.submitOrder(
            order(type = BrokerOrderType.LIMIT, limit = "99")
        ) as BrokerOrderSubmission.Accepted
        assertEquals(BrokerOrderStatus.ACCEPTED, accepted.order.status)
        assertTrue(paper.listExecutions("paper-1").isEmpty())

        quotes.quote = quote(bid = "97", ask = "98", observedAt = 950L)
        val processed = paper.processPendingOrders().single()
        assertEquals(BrokerOrderStatus.FILLED, processed.status)
        assertEquals(0, paper.listExecutions("paper-1").single().price.compareTo(d("98.098")))
    }

    @Test
    fun partialFillRemainsOpenAndCanCompleteOnLaterLiquidity() = runBlocking {
        val (paper, quotes) = broker(quote(askLiquidity = "1.5"))
        val accepted = paper.submitOrder(
            order(type = BrokerOrderType.LIMIT, limit = "101", tif = BrokerTimeInForce.GOOD_TIL_CANCELLED)
        ) as BrokerOrderSubmission.Accepted
        assertEquals(BrokerOrderStatus.PARTIALLY_FILLED, accepted.order.status)
        assertEquals(0, accepted.order.filledQuantity.compareTo(d("1.5")))

        quotes.quote = quote(askLiquidity = "0.5", observedAt = 950L)
        val completed = paper.processPendingOrders().single()
        assertEquals(BrokerOrderStatus.FILLED, completed.status)
        assertEquals(0, completed.filledQuantity.compareTo(d("2")))
        assertEquals(2, paper.listExecutions("paper-1").size)
    }

    @Test
    fun immediateOrCancelKeepsPartialFillAndCancelsTheRemainder() = runBlocking {
        val (paper) = broker(quote(askLiquidity = "1"))
        val accepted = paper.submitOrder(
            order(tif = BrokerTimeInForce.IMMEDIATE_OR_CANCEL)
        ) as BrokerOrderSubmission.Accepted

        assertEquals(BrokerOrderStatus.CANCELLED, accepted.order.status)
        assertEquals(0, accepted.order.filledQuantity.compareTo(d("1")))
        assertEquals(1, paper.listExecutions("paper-1").size)
    }

    @Test
    fun fillOrKillRejectsWithoutAnyPartialExecutionWhenLiquidityIsInsufficient() = runBlocking {
        val (paper) = broker(quote(askLiquidity = "1"))
        val result = paper.submitOrder(order(tif = BrokerTimeInForce.FILL_OR_KILL))

        assertTrue(result is BrokerOrderSubmission.Rejected)
        assertEquals(BrokerErrorCategory.VALIDATION, (result as BrokerOrderSubmission.Rejected).reason.category)
        assertTrue(paper.listExecutions("paper-1").isEmpty())
    }

    @Test
    fun insufficientCashAndInsufficientPositionAreRejectedWithoutMutation() = runBlocking {
        val (buyer) = broker(cash = "100")
        val buy = buyer.submitOrder(order())
        assertTrue(buy is BrokerOrderSubmission.Rejected)
        assertEquals(0, buyer.getAccountSnapshot("paper-1").balances.single().cash.compareTo(d("100")))

        val (seller) = broker(positions = listOf(PaperPositionSeed("instrument-1", d("1"), d("80"))))
        val sell = seller.submitOrder(order(side = BrokerOrderSide.SELL, quantity = "2"))
        assertTrue(sell is BrokerOrderSubmission.Rejected)
        assertEquals(0, seller.getAccountSnapshot("paper-1").positions.single().quantity.compareTo(d("1")))
    }

    @Test
    fun rejectsQuoteWhenEitherSideTimestampIsStaleEvenIfObservedAtIsFresh() = runBlocking {
        val staleBid = quote().copy(
            observedAtEpochMillis = 400L,
            bidObservedAtEpochMillis = 400L,
            askObservedAtEpochMillis = 950L
        )
        val (paper, source) = broker(staleBid)
        val result = paper.submitOrder(order())
        assertTrue(result is BrokerOrderSubmission.Rejected)
        assertEquals(staleBid, source.quote)
    }

    @Test
    fun newerAskWithUnchangedOldestTimestampResetsSharedQuoteLiquidity() = runBlocking {
        val firstQuote = quote(askLiquidity = "5").copy(
            observedAtEpochMillis = 900L,
            bidObservedAtEpochMillis = 900L,
            askObservedAtEpochMillis = 950L
        )
        val (paper, source) = broker(firstQuote)
        val first = paper.submitOrder(order(quantity = "2")) as BrokerOrderSubmission.Accepted
        assertEquals(0, first.order.filledQuantity.compareTo(d("2")))

        source.quote = quote(askLiquidity = "5").copy(
            observedAtEpochMillis = 900L,
            bidObservedAtEpochMillis = 900L,
            askObservedAtEpochMillis = 1_000L
        )
        val second = paper.submitOrder(order(id = "client-2", quantity = "4")) as BrokerOrderSubmission.Accepted
        assertEquals(0, second.order.filledQuantity.compareTo(d("4")))
    }

    @Test
    fun quoteSizeCorrectionAtSameTimestampsResetsLiquidityToTheCorrectedSize() = runBlocking {
        val firstQuote = quote(askLiquidity = "5").copy(
            observedAtEpochMillis = 900L,
            bidObservedAtEpochMillis = 900L,
            askObservedAtEpochMillis = 950L,
            source = "EODHD_US_DELAYED"
        )
        val (paper, source) = broker(firstQuote)
        paper.submitOrder(order(quantity = "2")) as BrokerOrderSubmission.Accepted

        source.quote = firstQuote.copy(askAvailableQuantity = d("1"))
        val corrected = paper.submitOrder(order(id = "client-2", quantity = "2")) as BrokerOrderSubmission.Accepted

        assertEquals(0, corrected.order.filledQuantity.compareTo(d("1")))
    }

    @Test
    fun restoresDistinctLiquiditySnapshotsWhenOneSideAdvancesAtSameOldestTimestamp() = runBlocking {
        val firstQuote = quote(askLiquidity = "5").copy(
            observedAtEpochMillis = 900L,
            bidObservedAtEpochMillis = 900L,
            askObservedAtEpochMillis = 950L
        )
        val (paper, source) = broker(firstQuote)
        paper.submitOrder(order(quantity = "2")) as BrokerOrderSubmission.Accepted

        val secondQuote = quote(askLiquidity = "5").copy(
            observedAtEpochMillis = 900L,
            bidObservedAtEpochMillis = 900L,
            askObservedAtEpochMillis = 1_000L
        )
        source.quote = secondQuote
        paper.submitOrder(order(id = "client-2", quantity = "4")) as BrokerOrderSubmission.Accepted

        val restored = broker(secondQuote, restoredState = paper.exportState()).first
        val afterRestart = restored.submitOrder(order(id = "client-3", quantity = "2")) as BrokerOrderSubmission.Accepted

        assertEquals(0, afterRestart.order.filledQuantity.compareTo(d("1")))
    }

    @Test
    fun rejectsOutOfOrderAskEvenWhenOldestSideTimestampAdvanced() = runBlocking {
        val firstQuote = quote().copy(
            observedAtEpochMillis = 900L,
            bidObservedAtEpochMillis = 900L,
            askObservedAtEpochMillis = 1_000L
        )
        val (paper, source) = broker(firstQuote)
        assertTrue(paper.submitOrder(order()) is BrokerOrderSubmission.Accepted)

        source.quote = quote().copy(
            observedAtEpochMillis = 950L,
            bidObservedAtEpochMillis = 950L,
            askObservedAtEpochMillis = 950L
        )
        assertTrue(paper.submitOrder(order(id = "client-2")) is BrokerOrderSubmission.Rejected)
    }

    @Test
    fun staleMissingOrClosedMarketQuoteRejectsOrderFailClosed() = runBlocking {
        val (stale) = broker(quote(observedAt = 100L))
        assertTrue(stale.submitOrder(order()) is BrokerOrderSubmission.Rejected)

        val (missing) = broker(quote = null)
        assertTrue(missing.submitOrder(order()) is BrokerOrderSubmission.Rejected)

        val (closed) = broker(quote(open = false))
        assertTrue(closed.submitOrder(order()) is BrokerOrderSubmission.Rejected)

        val (unsupportedMarket) = broker(quote(marketId = "XNYS"))
        assertTrue(unsupportedMarket.submitOrder(order()) is BrokerOrderSubmission.Rejected)
    }

    @Test
    fun repeatedClientOrderIdIsIdempotentAndPayloadConflictIsRejected() = runBlocking {
        val (paper) = broker()
        val first = paper.submitOrder(order()) as BrokerOrderSubmission.Accepted
        val retry = paper.submitOrder(order()) as BrokerOrderSubmission.Accepted
        assertEquals(first.order, retry.order)
        assertEquals(1, paper.listExecutions("paper-1").size)

        val conflict = paper.submitOrder(order(quantity = "3")) as BrokerOrderSubmission.Rejected
        assertEquals(BrokerErrorCategory.IDEMPOTENCY_CONFLICT, conflict.reason.category)
        assertEquals(1, paper.listExecutions("paper-1").size)
    }

    @Test
    fun cancellationIsIdempotentAndDayOrdersExpireAtSessionClose() = runBlocking {
        val (paper) = broker()
        val resting = paper.submitOrder(
            order(type = BrokerOrderType.LIMIT, limit = "90", tif = BrokerTimeInForce.GOOD_TIL_CANCELLED)
        ) as BrokerOrderSubmission.Accepted
        val cancelled = paper.cancelOrder(resting.order.brokerOrderId) as BrokerCancellationResult.Cancelled
        assertEquals(BrokerOrderStatus.CANCELLED, cancelled.order.status)
        assertEquals(cancelled, paper.cancelOrder(resting.order.brokerOrderId))

        val dayOrder = paper.submitOrder(
            order(id = "day", type = BrokerOrderType.LIMIT, limit = "90", tif = BrokerTimeInForce.DAY)
        ) as BrokerOrderSubmission.Accepted
        val expired = paper.expireDayOrders(5_000L).single()
        assertEquals(dayOrder.order.brokerOrderId, expired.brokerOrderId)
        assertEquals(BrokerOrderStatus.EXPIRED, expired.status)
    }

    @Test
    fun unsupportedStopAndReplacementAreExplicitlyRejected() = runBlocking {
        val (paper) = broker()
        val stop = paper.submitOrder(order(type = BrokerOrderType.STOP, stop = "95"))
            as BrokerOrderSubmission.Rejected
        assertEquals(BrokerErrorCategory.UNSUPPORTED_OPERATION, stop.reason.category)
        val result = paper.replaceOrder("missing", d("99")) as BrokerReplaceResult.Rejected
        assertEquals(BrokerErrorCategory.UNSUPPORTED_OPERATION, result.error.category)
    }

    @Test
    fun reconciliationReturnsTheSamePaperAccountSnapshotAndExecutionHistory() = runBlocking {
        val (paper) = broker()
        paper.submitOrder(order())
        val reconciliation = paper.reconcile("paper-1")

        assertTrue(reconciliation.complete)
        assertEquals("paper-1", reconciliation.accountId)
        assertEquals(paper.getAccountSnapshot("paper-1"), reconciliation.snapshot)
        assertEquals(1, paper.listExecutions("paper-1").size)
    }
    @Test
    fun restingBuyReservesCashAndCancellationReleasesBuyingPower() = runBlocking {
        val (paper) = broker(cash = "1000")
        val resting = paper.submitOrder(
            order(type = BrokerOrderType.LIMIT, quantity = "2", limit = "90",
                tif = BrokerTimeInForce.GOOD_TIL_CANCELLED)
        ) as BrokerOrderSubmission.Accepted

        assertEquals(BrokerOrderStatus.ACCEPTED, resting.order.status)
        assertEquals(0, paper.getAccountSnapshot("paper-1").balances.single().buyingPower
            .compareTo(d("819.32")))
        val overcommitted = paper.submitOrder(order(id = "market", quantity = "9"))
        assertTrue(overcommitted is BrokerOrderSubmission.Rejected)

        paper.cancelOrder(resting.order.brokerOrderId)
        assertEquals(0, paper.getAccountSnapshot("paper-1").balances.single().buyingPower
            .compareTo(d("1000")))
    }

    @Test
    fun restingSellReservesPositionQuantityFromOtherOrders() = runBlocking {
        val (paper) = broker(
            positions = listOf(PaperPositionSeed("instrument-1", d("2"), d("80")))
        )
        val resting = paper.submitOrder(
            order(side = BrokerOrderSide.SELL, type = BrokerOrderType.LIMIT,
                quantity = "1", limit = "110", tif = BrokerTimeInForce.GOOD_TIL_CANCELLED)
        ) as BrokerOrderSubmission.Accepted
        assertEquals(0, paper.getAccountSnapshot("paper-1").positions.single().availableQuantity
            .compareTo(d("1")))
        assertTrue(paper.submitOrder(
            order(id = "second-sell", side = BrokerOrderSide.SELL, quantity = "2")
        ) is BrokerOrderSubmission.Rejected)
        paper.cancelOrder(resting.order.brokerOrderId)
        assertEquals(0, paper.getAccountSnapshot("paper-1").positions.single().availableQuantity
            .compareTo(d("2")))
    }

    @Test
    fun earlySessionCloseFromLatestQuoteShortensDayOrderExpiry() = runBlocking {
        val (paper, quotes) = broker()
        val resting = paper.submitOrder(
            order(type = BrokerOrderType.LIMIT, limit = "90", tif = BrokerTimeInForce.DAY)
        ) as BrokerOrderSubmission.Accepted

        quotes.quote = quote(open = false, observedAt = 950L).copy(sessionClosesAtEpochMillis = 2_000L)
        paper.processPendingOrders()
        val expired = paper.expireDayOrders(2_000L).single()

        assertEquals(resting.order.brokerOrderId, expired.brokerOrderId)
        assertEquals(BrokerOrderStatus.EXPIRED, expired.status)
    }

    @Test
    fun marketOrderDoesNotLeaveAnUnboundedRemainderResting() = runBlocking {
        val (paper) = broker(quote(askLiquidity = "1"))
        val accepted = paper.submitOrder(order(tif = BrokerTimeInForce.GOOD_TIL_CANCELLED))
            as BrokerOrderSubmission.Accepted

        assertEquals(BrokerOrderStatus.CANCELLED, accepted.order.status)
        assertEquals(0, accepted.order.filledQuantity.compareTo(d("1")))
        assertTrue(paper.processPendingOrders().isEmpty())
    }

    @Test
    fun marketSellCreditsNetProceedsAndRemovesFullyLiquidatedPosition() = runBlocking {
        val (paper) = broker(
            positions = listOf(PaperPositionSeed("instrument-1", d("2"), d("80")))
        )
        val accepted = paper.submitOrder(order(side = BrokerOrderSide.SELL))
            as BrokerOrderSubmission.Accepted

        assertEquals(BrokerOrderStatus.FILLED, accepted.order.status)
        val execution = paper.listExecutions("paper-1").single()
        assertEquals(0, execution.price.compareTo(d("98.901")))
        assertEquals(0, execution.fee.compareTo(d("0.697802")))
        assertEquals(0, paper.getAccountSnapshot("paper-1").balances.single().cash
            .compareTo(d("10197.104198")))
        assertTrue(paper.getAccountSnapshot("paper-1").positions.isEmpty())
    }

    @Test
    fun multipleOrdersCannotConsumeTheSameQuoteLiquidityTwice() = runBlocking {
        val (paper, quotes) = broker(quote(askLiquidity = "1"))
        val first = paper.submitOrder(order(id = "first", quantity = "1"))
            as BrokerOrderSubmission.Accepted
        val second = paper.submitOrder(order(id = "second", quantity = "1"))
            as BrokerOrderSubmission.Accepted

        assertEquals(BrokerOrderStatus.FILLED, first.order.status)
        assertEquals(BrokerOrderStatus.CANCELLED, second.order.status)
        assertEquals(0, second.order.filledQuantity.compareTo(BigDecimal.ZERO))
        assertEquals(1, paper.listExecutions("paper-1").size)

        quotes.quote = quote(askLiquidity = "1", observedAt = 950L)
        val third = paper.submitOrder(order(id = "third", quantity = "1"))
            as BrokerOrderSubmission.Accepted
        assertEquals(BrokerOrderStatus.FILLED, third.order.status)
        assertEquals(2, paper.listExecutions("paper-1").size)

        quotes.quote = quote(askLiquidity = "10", observedAt = 940L)
        assertTrue(paper.submitOrder(order(id = "out-of-order", quantity = "1"))
            is BrokerOrderSubmission.Rejected)
    }

    @Test
    fun concurrentRetriesOfSameClientOrderIdProduceExactlyOneExecution() = runBlocking {
        val (paper) = broker()
        val results = coroutineScope {
            (1..16).map {
                async(Dispatchers.Default) { paper.submitOrder(order()) }
            }.awaitAll()
        }
        val accepted = results.map { it as BrokerOrderSubmission.Accepted }

        assertEquals(1, accepted.map { it.order.brokerOrderId }.distinct().size)
        assertEquals(1, paper.listExecutions("paper-1").size)
    }

}
