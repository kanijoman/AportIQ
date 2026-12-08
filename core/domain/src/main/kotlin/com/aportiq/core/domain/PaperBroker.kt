package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext

data class PaperMarketQuote(
    val instrumentId: String,
    val marketId: String,
    val currency: String,
    val bidPrice: BigDecimal,
    val askPrice: BigDecimal,
    val bidAvailableQuantity: BigDecimal,
    val askAvailableQuantity: BigDecimal,
    val observedAtEpochMillis: Long,
    val sessionOpen: Boolean,
    val sessionClosesAtEpochMillis: Long,
    val bidObservedAtEpochMillis: Long = observedAtEpochMillis,
    val askObservedAtEpochMillis: Long = observedAtEpochMillis,
    val source: String = "UNSPECIFIED",
    val bidPrice: BigDecimal? = null,
    val askPrice: BigDecimal? = null,
    val bidAvailableQuantity: BigDecimal? = null,
    val askAvailableQuantity: BigDecimal? = null
)

fun interface PaperMarketDataSource {
    /** Local quote source only. This contract has no URL, credentials or HTTP client. */
    fun quoteFor(instrumentId: String): PaperMarketQuote?
}

data class PaperPositionSeed(
    val instrumentId: String,
    val quantity: BigDecimal,
    val averageEntryPrice: BigDecimal
)

data class PaperBrokerAccountConfig(
    val accountId: String,
    val displayName: String,
    val currency: String,
    val initialCash: BigDecimal,
    val initialPositions: List<PaperPositionSeed> = emptyList()
)

data class PaperBrokerPositionStateSnapshot(
    val instrumentId: String,
    val quantity: BigDecimal,
    val averageEntryPrice: BigDecimal
)

data class PaperBrokerAccountStateSnapshot(
    val accountId: String,
    val cash: BigDecimal,
    val positions: List<PaperBrokerPositionStateSnapshot>
)

data class PaperBrokerRequestSnapshot(
    val accountId: String,
    val clientOrderId: String,
    val request: BrokerOrderRequest
)

data class PaperBrokerQuoteLiquiditySnapshot(
    val instrumentId: String,
    val marketId: String,
    val currency: String,
    val observedAtEpochMillis: Long,
    val bidRemaining: BigDecimal,
    val askRemaining: BigDecimal,
    val bidObservedAtEpochMillis: Long = observedAtEpochMillis,
    val askObservedAtEpochMillis: Long = observedAtEpochMillis,
    val source: String = "UNSPECIFIED"
)

/** Complete versioned state needed to resume the deterministic simulator without resetting liquidity or idempotency. */
data class PaperBrokerStateSnapshot(
    val schemaVersion: Int,
    val accounts: List<PaperBrokerAccountStateSnapshot>,
    val requests: List<PaperBrokerRequestSnapshot>,
    val orders: List<BrokerOrder>,
    val executions: List<BrokerExecution>,
    val orderSessionCloses: Map<String, Long>,
    val buyReservationPrices: Map<String, BigDecimal>,
    val latestQuoteTimestamps: Map<String, Long>,
    val quoteLiquidity: List<PaperBrokerQuoteLiquiditySnapshot>,
    val orderSequence: Long,
    val executionSequence: Long,
    val latestBidQuoteTimestamps: Map<String, Long> = emptyMap(),
    val latestAskQuoteTimestamps: Map<String, Long> = emptyMap()
)

data class PaperExecutionPolicy(
    val maxQuoteAgeMillis: Long,
    /** 10 means ten basis points; applied adversely to bid/ask. */
    val slippageBps: BigDecimal,
    val fixedFee: BigDecimal,
    /** Fractional fee rate: 0.001 means 0.1% of notional per fill. */
    val proportionalFeeRate: BigDecimal
)

private data class PaperPositionState(
    var quantity: BigDecimal,
    var averageEntryPrice: BigDecimal
)

private data class PaperAccountState(
    val config: PaperBrokerAccountConfig,
    var cash: BigDecimal,
    val positions: MutableMap<String, PaperPositionState>
)

private data class PaperQuoteKey(
    val instrumentId: String,
    val marketId: String,
    val currency: String,
    val observedAtEpochMillis: Long,
    val bidObservedAtEpochMillis: Long,
    val askObservedAtEpochMillis: Long,
    val source: String,
    val bidPrice: BigDecimal?,
    val askPrice: BigDecimal?,
    val bidAvailableQuantity: BigDecimal?,
    val askAvailableQuantity: BigDecimal?
)

private class PaperLiquidity(
    bidAvailableQuantity: BigDecimal,
    askAvailableQuantity: BigDecimal
) {
    var bidRemaining: BigDecimal = bidAvailableQuantity
    var askRemaining: BigDecimal = askAvailableQuantity
    constructor(quote: PaperMarketQuote) : this(quote.bidAvailableQuantity, quote.askAvailableQuantity)
}

/**
 * Deterministic, in-memory paper implementation of [BrokerPort].
 *
 * It has no transport, credentials, endpoint or live-broker dependency. Fills
 * use only the injected local quote source and explicit slippage/fee policy.
 * State is intentionally process-local; callers that need durable simulation
 * history must persist orders and executions in their own repository.
 */
class PaperBroker(
    accounts: List<PaperBrokerAccountConfig>,
    private val marketDataSource: PaperMarketDataSource,
    private val policy: PaperExecutionPolicy,
    private val now: () -> Long,
    private val supportedMarkets: Set<String>,
    restoredState: PaperBrokerStateSnapshot? = null
) : BrokerPort {
    override val providerId: String = "aportiq-paper"

    private val stateLock = Any()
    private val accountStates = linkedMapOf<String, PaperAccountState>()
    private val requests = mutableMapOf<Pair<String, String>, BrokerOrderRequest>()
    private val orders = linkedMapOf<String, BrokerOrder>()
    private val orderSessionCloses = mutableMapOf<String, Long>()
    private val buyReservationPrices = mutableMapOf<String, BigDecimal>()
    private val latestQuoteTimestamps = mutableMapOf<String, Long>()
    private val latestBidQuoteTimestamps = mutableMapOf<String, Long>()
    private val latestAskQuoteTimestamps = mutableMapOf<String, Long>()
    private val quoteLiquidity = mutableMapOf<PaperQuoteKey, PaperLiquidity>()
    private val executions = mutableListOf<BrokerExecution>()
    private var orderSequence = 0L
    private var executionSequence = 0L

    init {
        require(accounts.isNotEmpty()) { "Paper broker requires at least one account" }
        require(accounts.map { it.accountId }.distinct().size == accounts.size) {
            "Paper broker account IDs must be unique"
        }
        require(policy.maxQuoteAgeMillis > 0L) { "Maximum quote age must be positive" }
        require(policy.slippageBps.signum() >= 0 &&
            policy.slippageBps < BigDecimal("10000")
        ) { "Slippage must be non-negative and below 10000 bps" }
        require(policy.fixedFee.signum() >= 0 && policy.proportionalFeeRate.signum() >= 0) {
            "Paper fees cannot be negative"
        }
        require(supportedMarkets.isNotEmpty() && supportedMarkets.all { it.isNotBlank() }) {
            "At least one explicit supported market ID is required"
        }

        accounts.forEach { config ->
            require(config.accountId.isNotBlank() && config.displayName.isNotBlank()) {
                "Paper account ID and display name are required"
            }
            require(config.currency.matches(Regex("[A-Z]{3}"))) {
                "Paper account currency must be an uppercase ISO code"
            }
            require(config.initialCash.signum() >= 0) { "Initial cash cannot be negative" }
            require(config.initialPositions.map { it.instrumentId }.distinct().size ==
                config.initialPositions.size
            ) { "Initial paper positions must have unique instrument IDs" }
            val positions = config.initialPositions.associate { seed ->
                require(seed.instrumentId.isNotBlank() && seed.quantity.signum() > 0 &&
                    seed.averageEntryPrice.signum() > 0
                ) { "Initial paper positions require an instrument, positive quantity and price" }
                seed.instrumentId to PaperPositionState(seed.quantity, seed.averageEntryPrice)
            }.toMutableMap()
            accountStates[config.accountId] = PaperAccountState(config, config.initialCash, positions)
        }
        restoredState?.let { restoreState(it) }
    }

    /** Export a lossless state image; persist it with PaperTradingRepository before acknowledging durable operation. */
    suspend fun exportState(): PaperBrokerStateSnapshot = synchronized(stateLock) {
        PaperBrokerStateSnapshot(
            schemaVersion = 1,
            accounts = accountStates.values.map { account ->
                PaperBrokerAccountStateSnapshot(
                    account.config.accountId, account.cash,
                    account.positions.toSortedMap().map { (instrumentId, position) ->
                        PaperBrokerPositionStateSnapshot(instrumentId, position.quantity, position.averageEntryPrice)
                    }
                )
            },
            requests = requests.map { (key, request) -> PaperBrokerRequestSnapshot(key.first, key.second, request) },
            orders = orders.values.toList(),
            executions = executions.toList(),
            orderSessionCloses = orderSessionCloses.toMap(),
            buyReservationPrices = buyReservationPrices.toMap(),
            latestQuoteTimestamps = latestQuoteTimestamps.toMap(),
            quoteLiquidity = quoteLiquidity.map { (key, liquidity) ->
                PaperBrokerQuoteLiquiditySnapshot(
                    key.instrumentId, key.marketId, key.currency, key.observedAtEpochMillis,
                    liquidity.bidRemaining, liquidity.askRemaining,
                    key.bidObservedAtEpochMillis, key.askObservedAtEpochMillis, key.source,
                    key.bidPrice, key.askPrice, key.bidAvailableQuantity, key.askAvailableQuantity
                )
            },
            orderSequence = orderSequence,
            executionSequence = executionSequence,
            latestBidQuoteTimestamps = latestBidQuoteTimestamps.toMap(),
            latestAskQuoteTimestamps = latestAskQuoteTimestamps.toMap()
        )
    }

    private fun restoreState(state: PaperBrokerStateSnapshot) {
        require(state.schemaVersion == 1) { "Unsupported PaperBroker state schema" }
        require(state.accounts.map { it.accountId }.toSet() == accountStates.keys) {
            "Persisted PaperBroker accounts do not match configured accounts"
        }
        state.accounts.forEach { saved ->
            require(saved.cash.signum() >= 0) { "Persisted paper cash cannot be negative" }
            val account = requireNotNull(accountStates[saved.accountId])
            require(saved.positions.map { it.instrumentId }.distinct().size == saved.positions.size)
            account.cash = saved.cash
            account.positions.clear()
            saved.positions.forEach { position ->
                require(position.instrumentId.isNotBlank() && position.quantity.signum() > 0 &&
                    position.averageEntryPrice.signum() > 0
                ) { "Persisted paper position is invalid" }
                account.positions[position.instrumentId] =
                    PaperPositionState(position.quantity, position.averageEntryPrice)
            }
        }
        require(state.orders.map { it.brokerOrderId }.distinct().size == state.orders.size)
        require(state.executions.map { it.executionId }.distinct().size == state.executions.size)
        require(state.requests.map { it.accountId to it.clientOrderId }.distinct().size == state.requests.size)
        require(state.orders.all { it.accountId in accountStates })
        require(state.executions.all { it.accountId in accountStates && it.brokerOrderId in state.orders.map { order -> order.brokerOrderId } })
        require(state.orderSessionCloses.keys.all { id -> state.orders.any { it.brokerOrderId == id } })
        require(state.buyReservationPrices.keys.all { id -> state.orders.any { it.brokerOrderId == id } })
        require(state.buyReservationPrices.values.all { it.signum() > 0 })
        require(state.latestQuoteTimestamps.values.all { it >= 0L })
        require(state.latestBidQuoteTimestamps.values.all { it >= 0L })
        require(state.latestAskQuoteTimestamps.values.all { it >= 0L })
        require(state.quoteLiquidity.map {
            listOf(
                it.instrumentId, it.marketId, it.currency, it.observedAtEpochMillis,
                it.bidObservedAtEpochMillis, it.askObservedAtEpochMillis, it.source,
                it.bidPrice, it.askPrice, it.bidAvailableQuantity, it.askAvailableQuantity
            )
        }.distinct().size == state.quoteLiquidity.size)
        require(state.quoteLiquidity.all { it.bidRemaining.signum() >= 0 && it.askRemaining.signum() >= 0 })
        require(state.orderSequence >= state.orders.size.toLong() && state.executionSequence >= state.executions.size.toLong())
        state.requests.forEach { saved ->
            require(saved.request.accountId == saved.accountId && saved.request.clientOrderId == saved.clientOrderId)
            requests[saved.accountId to saved.clientOrderId] = saved.request
        }
        state.orders.forEach { orders[it.brokerOrderId] = it }
        state.executions.forEach { executions.add(it) }
        orderSessionCloses.putAll(state.orderSessionCloses)
        buyReservationPrices.putAll(state.buyReservationPrices)
        latestQuoteTimestamps.putAll(state.latestQuoteTimestamps)
        latestBidQuoteTimestamps.putAll(state.latestBidQuoteTimestamps)
        latestAskQuoteTimestamps.putAll(state.latestAskQuoteTimestamps)
        state.quoteLiquidity.forEach { saved ->
            val key = PaperQuoteKey(
                saved.instrumentId, saved.marketId, saved.currency, saved.observedAtEpochMillis,
                saved.bidObservedAtEpochMillis, saved.askObservedAtEpochMillis, saved.source,
                saved.bidPrice, saved.askPrice, saved.bidAvailableQuantity, saved.askAvailableQuantity
            )
            quoteLiquidity[key] = PaperLiquidity(saved.bidRemaining, saved.askRemaining)
            latestBidQuoteTimestamps[saved.instrumentId] = maxOf(
                latestBidQuoteTimestamps[saved.instrumentId] ?: 0L,
                saved.bidObservedAtEpochMillis
            )
            latestAskQuoteTimestamps[saved.instrumentId] = maxOf(
                latestAskQuoteTimestamps[saved.instrumentId] ?: 0L,
                saved.askObservedAtEpochMillis
            )
        }
        orderSequence = state.orderSequence
        executionSequence = state.executionSequence
    }

    override suspend fun capabilities() = synchronized(stateLock) { BrokerCapabilities(
        paperTrading = true,
        liveTrading = false,
        supportsMarketOrders = true,
        supportsLimitOrders = true,
        supportsStopOrders = false,
        supportsFractionalQuantity = true,
        supportsOrderReplacement = false,
        supportedTimeInForce = setOf(
            BrokerTimeInForce.DAY,
            BrokerTimeInForce.GOOD_TIL_CANCELLED,
            BrokerTimeInForce.IMMEDIATE_OR_CANCEL,
            BrokerTimeInForce.FILL_OR_KILL
        ),
        supportedCurrencies = accountStates.values.map { it.config.currency }.toSet(),
        supportedMarkets = supportedMarkets
    ) }

    override suspend fun listAccounts(): List<BrokerAccount> = synchronized(stateLock) {
        accountStates.values.map { state ->
            BrokerAccount(
                accountId = state.config.accountId,
                displayName = state.config.displayName,
                currency = state.config.currency,
                status = BrokerAccountStatus.ACTIVE
            )
        }
    }

    override suspend fun getAccountSnapshot(accountId: String): BrokerAccountSnapshot =
        synchronized(stateLock) { snapshot(requireAccount(accountId)) }

    override suspend fun listOrders(
        accountId: String,
        status: Set<BrokerOrderStatus>
    ): List<BrokerOrder> = synchronized(stateLock) {
        requireAccount(accountId)
        orders.values.filter {
            it.accountId == accountId && (status.isEmpty() || it.status in status)
        }
    }

    override suspend fun findOrderByClientOrderId(
        accountId: String,
        clientOrderId: String
    ): BrokerOrder? = synchronized(stateLock) {
        requireAccount(accountId)
        orders.values.singleOrNull {
            it.accountId == accountId && it.clientOrderId == clientOrderId
        }
    }

    override suspend fun submitOrder(request: BrokerOrderRequest): BrokerOrderSubmission = synchronized(stateLock) {
        val account = accountStates[request.accountId]
            ?: return@synchronized rejected(BrokerErrorCategory.NOT_FOUND, "Paper account not found")
        val key = request.accountId to request.clientOrderId
        requests[key]?.let { previous ->
            if (previous != request) {
                return@synchronized rejected(
                    BrokerErrorCategory.IDEMPOTENCY_CONFLICT,
                    "clientOrderId was already used with a different order payload"
                )
            }
            val existing = orders.values.single {
                it.accountId == request.accountId && it.clientOrderId == request.clientOrderId
            }
            return@synchronized BrokerOrderSubmission.Accepted(existing)
        }

        if (request.orderType == BrokerOrderType.STOP) {
            return@synchronized rejected(BrokerErrorCategory.UNSUPPORTED_OPERATION, "Paper broker does not support stop orders")
        }
        if (request.currency != account.config.currency) {
            return@synchronized rejected(BrokerErrorCategory.VALIDATION, "Order currency must match the paper account currency")
        }
        val evaluatedAt = now()
        if (evaluatedAt < 0L) {
            return@synchronized rejected(BrokerErrorCategory.VALIDATION, "Paper broker clock must be non-negative")
        }
        val quoteResult = validatedQuote(request.instrumentId, request.currency, evaluatedAt)
        val quote = quoteResult.first
            ?: return@synchronized BrokerOrderSubmission.Rejected(requireNotNull(quoteResult.second))
        if (!quote.sessionOpen || quote.sessionClosesAtEpochMillis <= evaluatedAt) {
            return@synchronized rejected(BrokerErrorCategory.VALIDATION, "Market session is closed")
        }

        if (request.side == BrokerOrderSide.SELL) {
            val position = account.positions[request.instrumentId]
                ?: return@synchronized rejected(BrokerErrorCategory.VALIDATION, "No paper position is available to sell")
            val reserved = reservedSellQuantity(request.accountId, request.instrumentId)
            if (position.quantity.subtract(reserved) < request.quantity) {
                return@synchronized rejected(BrokerErrorCategory.VALIDATION, "Insufficient unreserved paper position quantity")
            }
        } else {
            val worstPrice = if (request.orderType == BrokerOrderType.LIMIT) {
                requireNotNull(request.limitPrice)
            } else adversePrice(quote.askPrice, BrokerOrderSide.BUY)
            val estimatedNotional = request.quantity.multiply(worstPrice)
            val estimatedFee = feeFor(estimatedNotional)
            val availableCash = account.cash.subtract(reservedBuyCash(request.accountId))
            if (estimatedNotional.add(estimatedFee) > availableCash) {
                return@synchronized rejected(BrokerErrorCategory.VALIDATION, "Insufficient unreserved paper cash for order and estimated fees")
            }
        }

        val marketable = isMarketable(request, quote)
        val liquidity = liquidityFor(quote)
        val available = availableLiquidity(request.side, liquidity)
        if (request.timeInForce == BrokerTimeInForce.FILL_OR_KILL &&
            (!marketable || available < request.quantity)
        ) {
            return@synchronized rejected(BrokerErrorCategory.VALIDATION, "FILL_OR_KILL order cannot be filled completely")
        }

        val submitted = BrokerOrder(
            brokerOrderId = "paper-order-${++orderSequence}",
            clientOrderId = request.clientOrderId,
            accountId = request.accountId,
            instrumentId = request.instrumentId,
            side = request.side,
            orderType = request.orderType,
            quantity = request.quantity,
            filledQuantity = BigDecimal.ZERO,
            limitPrice = request.limitPrice,
            stopPrice = request.stopPrice,
            currency = request.currency,
            timeInForce = request.timeInForce,
            status = BrokerOrderStatus.ACCEPTED,
            submittedAtEpochMillis = evaluatedAt,
            updatedAtEpochMillis = evaluatedAt
        )
        var result = if (marketable) {
            executeAvailable(submitted, account, quote, liquidity, evaluatedAt)
        } else submitted

        if ((request.timeInForce == BrokerTimeInForce.IMMEDIATE_OR_CANCEL ||
                request.orderType == BrokerOrderType.MARKET) &&
            result.filledQuantity < result.quantity
        ) {
            result = result.copy(status = BrokerOrderStatus.CANCELLED, updatedAtEpochMillis = evaluatedAt)
        }
        orders[result.brokerOrderId] = result
        requests[key] = request
        orderSessionCloses[result.brokerOrderId] = quote.sessionClosesAtEpochMillis
        if (request.side == BrokerOrderSide.BUY &&
            request.orderType == BrokerOrderType.LIMIT &&
            result.status in openStatuses
        ) {
            buyReservationPrices[result.brokerOrderId] = requireNotNull(request.limitPrice)
        }
        return@synchronized BrokerOrderSubmission.Accepted(result)
    }

    override suspend fun cancelOrder(brokerOrderId: String): BrokerCancellationResult = synchronized(stateLock) {
        val order = orders[brokerOrderId] ?: return@synchronized BrokerCancellationResult.Unknown(
            brokerOrderId,
            BrokerError(BrokerErrorCategory.NOT_FOUND, "Paper order not found")
        )
        if (order.status == BrokerOrderStatus.CANCELLED) {
            return@synchronized BrokerCancellationResult.Cancelled(order)
        }
        if (order.status in terminalStatuses) {
            return@synchronized BrokerCancellationResult.Rejected(
                order,
                BrokerError(BrokerErrorCategory.PERMANENT, "Paper order is already terminal")
            )
        }
        val cancelled = order.copy(status = BrokerOrderStatus.CANCELLED, updatedAtEpochMillis = now())
        orders[brokerOrderId] = cancelled
        return@synchronized BrokerCancellationResult.Cancelled(cancelled)
    }

    override suspend fun replaceOrder(
        brokerOrderId: String,
        newLimitPrice: BigDecimal
    ): BrokerReplaceResult = synchronized(stateLock) {
        BrokerReplaceResult.Rejected(
            orders[brokerOrderId],
            BrokerError(BrokerErrorCategory.UNSUPPORTED_OPERATION, "Paper order replacement is not supported")
        )
    }

    override suspend fun listExecutions(
        accountId: String,
        sinceEpochMillis: Long?
    ): List<BrokerExecution> = synchronized(stateLock) {
        requireAccount(accountId)
        executions.filter {
            it.accountId == accountId && (sinceEpochMillis == null || it.executedAtEpochMillis >= sinceEpochMillis)
        }
    }

    override suspend fun reconcile(accountId: String): BrokerReconciliation = synchronized(stateLock) {
        val snapshot = snapshot(requireAccount(accountId))
        BrokerReconciliation(
            accountId = accountId,
            reconciledAtEpochMillis = now(),
            snapshot = snapshot,
            warnings = emptyList(),
            complete = true
        )
    }

    /** Re-evaluates resting DAY/GTC orders against the latest local quotes. */
    suspend fun processPendingOrders(): List<BrokerOrder> = synchronized(stateLock) {
        val evaluatedAt = now()
        val updated = mutableListOf<BrokerOrder>()
        val pending = orders.values.filter { it.status in openStatuses }
            .sortedWith(compareBy<BrokerOrder> { it.submittedAtEpochMillis }.thenBy { it.brokerOrderId })
        pending.forEach { order ->
            val account = accountStates[order.accountId] ?: return@forEach
            val quoteResult = validatedQuote(order.instrumentId, order.currency, evaluatedAt)
            val quote = quoteResult.first ?: return@forEach
            // The latest quote carries the effective close, including any
            // exchange/operator early-close override known to the market layer.
            orderSessionCloses[order.brokerOrderId] = quote.sessionClosesAtEpochMillis
            if (order.timeInForce == BrokerTimeInForce.DAY &&
                quote.sessionClosesAtEpochMillis <= evaluatedAt
            ) {
                val expired = order.copy(
                    status = BrokerOrderStatus.EXPIRED,
                    updatedAtEpochMillis = evaluatedAt
                )
                orders[order.brokerOrderId] = expired
                updated += expired
                return@forEach
            }
            if (!quote.sessionOpen || quote.sessionClosesAtEpochMillis <= evaluatedAt ||
                !isMarketable(order.toRequest(), quote)
            ) return@forEach
            val liquidity = liquidityFor(quote)
            val result = executeAvailable(order, account, quote, liquidity, evaluatedAt)
            if (result != order) {
                orders[order.brokerOrderId] = result
                updated += result
            }
        }
        updated
    }

    /** Expires resting DAY orders at/after their quoted session close. */
    suspend fun expireDayOrders(atEpochMillis: Long): List<BrokerOrder> = synchronized(stateLock) {
        require(atEpochMillis >= 0L) { "Expiry timestamp cannot be negative" }
        val expired = orders.values.filter { order ->
            order.timeInForce == BrokerTimeInForce.DAY &&
                order.status in openStatuses &&
                (orderSessionCloses[order.brokerOrderId] ?: Long.MAX_VALUE) <= atEpochMillis
        }.map { order ->
            order.copy(status = BrokerOrderStatus.EXPIRED, updatedAtEpochMillis = atEpochMillis)
        }
        expired.forEach { orders[it.brokerOrderId] = it }
        expired
    }

    private fun executeAvailable(
        order: BrokerOrder,
        account: PaperAccountState,
        quote: PaperMarketQuote,
        liquidity: PaperLiquidity,
        evaluatedAt: Long
    ): BrokerOrder {
        val remaining = order.quantity.subtract(order.filledQuantity)
        if (remaining.signum() <= 0) return order.copy(status = BrokerOrderStatus.FILLED)
        val available = availableLiquidity(order.side, liquidity)
        val fillQuantity = minOf(remaining, available)
        if (fillQuantity.signum() <= 0) return order

        val price = executionPrice(order, quote)
        val notional = fillQuantity.multiply(price)
        val fee = feeFor(notional)
        if (order.side == BrokerOrderSide.BUY &&
            notional.add(fee).add(reservedBuyCash(order.accountId, excludingOrderId = order.brokerOrderId)) > account.cash
        ) return order
        val currentPosition = account.positions[order.instrumentId]
        if (order.side == BrokerOrderSide.SELL &&
            (currentPosition == null || currentPosition.quantity < fillQuantity)
        ) return order

        if (order.side == BrokerOrderSide.BUY) {
            account.cash = account.cash.subtract(notional).subtract(fee)
            val previousQuantity = currentPosition?.quantity ?: BigDecimal.ZERO
            val previousCost = currentPosition?.averageEntryPrice?.multiply(previousQuantity) ?: BigDecimal.ZERO
            val newQuantity = previousQuantity.add(fillQuantity)
            val averageEntry = previousCost.add(price.multiply(fillQuantity))
                .divide(newQuantity, MathContext.DECIMAL128)
            account.positions[order.instrumentId] = PaperPositionState(newQuantity, averageEntry)
            liquidity.askRemaining = liquidity.askRemaining.subtract(fillQuantity)
        } else {
            account.cash = account.cash.add(notional).subtract(fee)
            val newQuantity = requireNotNull(currentPosition).quantity.subtract(fillQuantity)
            if (newQuantity.signum() == 0) {
                account.positions.remove(order.instrumentId)
            } else {
                currentPosition.quantity = newQuantity
            }
            liquidity.bidRemaining = liquidity.bidRemaining.subtract(fillQuantity)
        }

        executions += BrokerExecution(
            executionId = "paper-execution-${++executionSequence}",
            brokerOrderId = order.brokerOrderId,
            accountId = order.accountId,
            instrumentId = order.instrumentId,
            side = order.side,
            quantity = fillQuantity,
            price = price,
            fee = fee,
            currency = order.currency,
            executedAtEpochMillis = evaluatedAt
        )
        val filled = order.filledQuantity.add(fillQuantity)
        return order.copy(
            filledQuantity = filled,
            status = if (filled.compareTo(order.quantity) >= 0) {
                BrokerOrderStatus.FILLED
            } else {
                BrokerOrderStatus.PARTIALLY_FILLED
            },
            updatedAtEpochMillis = evaluatedAt
        )
    }

    private fun validatedQuote(
        instrumentId: String,
        currency: String,
        evaluatedAt: Long
    ): Pair<PaperMarketQuote?, BrokerError?> {
        val quote = marketDataSource.quoteFor(instrumentId)
            ?: return null to BrokerError(BrokerErrorCategory.NOT_FOUND, "No paper market quote is available")
        if (quote.instrumentId != instrumentId || quote.marketId.isBlank() ||
            quote.currency != currency ||
            quote.marketId !in supportedMarkets ||
            quote.bidPrice.signum() <= 0 || quote.askPrice.signum() <= 0 ||
            quote.askPrice < quote.bidPrice ||
            quote.bidAvailableQuantity.signum() < 0 || quote.askAvailableQuantity.signum() < 0 ||
            quote.observedAtEpochMillis < 0L || quote.observedAtEpochMillis > evaluatedAt ||
            quote.bidObservedAtEpochMillis < 0L || quote.askObservedAtEpochMillis < 0L ||
            quote.bidObservedAtEpochMillis > evaluatedAt || quote.askObservedAtEpochMillis > evaluatedAt ||
            quote.observedAtEpochMillis != minOf(quote.bidObservedAtEpochMillis, quote.askObservedAtEpochMillis) ||
            quote.source.isBlank() ||
            quote.sessionClosesAtEpochMillis <= maxOf(quote.bidObservedAtEpochMillis, quote.askObservedAtEpochMillis)
        ) {
            return null to BrokerError(BrokerErrorCategory.VALIDATION, "Paper market quote is invalid or mismatched")
        }
        if (evaluatedAt - quote.bidObservedAtEpochMillis > policy.maxQuoteAgeMillis ||
            evaluatedAt - quote.askObservedAtEpochMillis > policy.maxQuoteAgeMillis
        ) {
            return null to BrokerError(BrokerErrorCategory.VALIDATION, "Paper bid or ask quote is stale")
        }
        val latest = latestQuoteTimestamps[instrumentId]
        val latestBid = latestBidQuoteTimestamps[instrumentId]
        val latestAsk = latestAskQuoteTimestamps[instrumentId]
        if ((latest != null && quote.observedAtEpochMillis < latest) ||
            (latestBid != null && quote.bidObservedAtEpochMillis < latestBid) ||
            (latestAsk != null && quote.askObservedAtEpochMillis < latestAsk)
        ) {
            return null to BrokerError(BrokerErrorCategory.VALIDATION, "Out-of-order paper bid/ask quote")
        }
        val key = quoteKey(quote)
        val quoteAdvanced = latest == null || quote.observedAtEpochMillis > latest ||
            latestBid == null || quote.bidObservedAtEpochMillis > latestBid ||
            latestAsk == null || quote.askObservedAtEpochMillis > latestAsk
        val quoteIdentityChanged = quoteLiquidity.keys.any { it.instrumentId == instrumentId } &&
            key !in quoteLiquidity
        if (quoteAdvanced) {
            latestQuoteTimestamps[instrumentId] = maxOf(latest ?: 0L, quote.observedAtEpochMillis)
            latestBidQuoteTimestamps[instrumentId] = maxOf(latestBid ?: 0L, quote.bidObservedAtEpochMillis)
            latestAskQuoteTimestamps[instrumentId] = maxOf(latestAsk ?: 0L, quote.askObservedAtEpochMillis)
            quoteLiquidity.keys.removeAll { it.instrumentId == instrumentId }
        } else if (quoteIdentityChanged) {
            // Preserve consumed liquidity for the previous same-timestamp quote
            // in case the provider later corrects back to that exact snapshot.
        }
        val key = quoteKey(quote)
        if (key !in quoteLiquidity) quoteLiquidity[key] = PaperLiquidity(quote)
        return quote to null
    }

    private fun liquidityFor(quote: PaperMarketQuote): PaperLiquidity =
        quoteLiquidity.getOrPut(quoteKey(quote)) { PaperLiquidity(quote) }

    private fun quoteKey(quote: PaperMarketQuote) = PaperQuoteKey(
        instrumentId = quote.instrumentId,
        marketId = quote.marketId,
        currency = quote.currency,
        observedAtEpochMillis = quote.observedAtEpochMillis,
        bidObservedAtEpochMillis = quote.bidObservedAtEpochMillis,
        askObservedAtEpochMillis = quote.askObservedAtEpochMillis,
        source = quote.source,
        bidPrice = quote.bidPrice.takeUnless { quote.source == "UNSPECIFIED" },
        askPrice = quote.askPrice.takeUnless { quote.source == "UNSPECIFIED" },
        bidAvailableQuantity = quote.bidAvailableQuantity.takeUnless { quote.source == "UNSPECIFIED" },
        askAvailableQuantity = quote.askAvailableQuantity.takeUnless { quote.source == "UNSPECIFIED" }
    )

    private fun isMarketable(request: BrokerOrderRequest, quote: PaperMarketQuote): Boolean =
        when (request.orderType) {
            BrokerOrderType.MARKET -> true
            BrokerOrderType.LIMIT -> when (request.side) {
                BrokerOrderSide.BUY -> quote.askPrice <= requireNotNull(request.limitPrice)
                BrokerOrderSide.SELL -> quote.bidPrice >= requireNotNull(request.limitPrice)
            }
            BrokerOrderType.STOP -> false
        }

    private fun executionPrice(order: BrokerOrder, quote: PaperMarketQuote): BigDecimal {
        val raw = adversePrice(
            if (order.side == BrokerOrderSide.BUY) quote.askPrice else quote.bidPrice,
            order.side
        )
        val limit = order.limitPrice ?: return raw
        return when (order.side) {
            BrokerOrderSide.BUY -> minOf(raw, limit)
            BrokerOrderSide.SELL -> maxOf(raw, limit)
        }
    }

    private fun adversePrice(price: BigDecimal, side: BrokerOrderSide): BigDecimal {
        val slippage = policy.slippageBps.divide(BigDecimal("10000"), MathContext.DECIMAL128)
        return when (side) {
            BrokerOrderSide.BUY -> price.multiply(BigDecimal.ONE.add(slippage))
            BrokerOrderSide.SELL -> price.multiply(BigDecimal.ONE.subtract(slippage))
        }
    }

    private fun feeFor(notional: BigDecimal): BigDecimal =
        policy.fixedFee.add(notional.multiply(policy.proportionalFeeRate))

    private fun availableLiquidity(side: BrokerOrderSide, liquidity: PaperLiquidity): BigDecimal =
        if (side == BrokerOrderSide.BUY) liquidity.askRemaining else liquidity.bidRemaining

    private fun reservedBuyCash(accountId: String, excludingOrderId: String? = null): BigDecimal =
        orders.values.asSequence()
            .filter {
                it.accountId == accountId && it.side == BrokerOrderSide.BUY &&
                    it.status in openStatuses && it.brokerOrderId != excludingOrderId
            }
            .fold(BigDecimal.ZERO) { total, order ->
                val price = buyReservationPrices[order.brokerOrderId] ?: return@fold total
                val remainingNotional = order.quantity.subtract(order.filledQuantity).multiply(price)
                total.add(remainingNotional).add(feeFor(remainingNotional))
            }

    private fun reservedSellQuantity(accountId: String, instrumentId: String): BigDecimal =
        orders.values.asSequence()
            .filter {
                it.accountId == accountId && it.instrumentId == instrumentId &&
                    it.side == BrokerOrderSide.SELL && it.status in openStatuses
            }
            .fold(BigDecimal.ZERO) { total, order ->
                total.add(order.quantity.subtract(order.filledQuantity))
            }

    private fun snapshot(account: PaperAccountState): BrokerAccountSnapshot =
        BrokerAccountSnapshot(
            accountId = account.config.accountId,
            observedAtEpochMillis = now(),
            balances = listOf(
                BrokerBalance(
                    currency = account.config.currency,
                    cash = account.cash,
                    buyingPower = account.cash.subtract(reservedBuyCash(account.config.accountId)).max(BigDecimal.ZERO),
                    unsettledCash = BigDecimal.ZERO
                )
            ),
            positions = account.positions.toSortedMap().map { (instrumentId, position) ->
                BrokerPosition(
                    instrumentId = instrumentId,
                    quantity = position.quantity,
                    availableQuantity = position.quantity.subtract(
                        reservedSellQuantity(account.config.accountId, instrumentId)
                    ).max(BigDecimal.ZERO),
                    averageEntryPrice = position.averageEntryPrice,
                    currency = account.config.currency
                )
            }
        )

    private fun requireAccount(accountId: String): PaperAccountState =
        accountStates[accountId] ?: throw BrokerPortException(
            BrokerError(BrokerErrorCategory.NOT_FOUND, "Paper account not found")
        )

    private fun rejected(category: BrokerErrorCategory, message: String) =
        BrokerOrderSubmission.Rejected(BrokerError(category, message))

    private fun BrokerOrder.toRequest() = BrokerOrderRequest(
        clientOrderId = clientOrderId,
        accountId = accountId,
        instrumentId = instrumentId,
        side = side,
        orderType = orderType,
        quantity = quantity,
        limitPrice = limitPrice,
        stopPrice = stopPrice,
        currency = currency,
        timeInForce = timeInForce
    )

    private companion object {
        val openStatuses = setOf(BrokerOrderStatus.ACCEPTED, BrokerOrderStatus.PARTIALLY_FILLED)
        val terminalStatuses = setOf(
            BrokerOrderStatus.FILLED,
            BrokerOrderStatus.REJECTED,
            BrokerOrderStatus.EXPIRED
        )
    }
}
