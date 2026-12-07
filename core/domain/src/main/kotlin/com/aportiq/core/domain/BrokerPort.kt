package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Provider-neutral broker boundary. Implementations must perform blocking I/O
 * off the caller thread and must never infer that an ambiguous submission failed.
 */
interface BrokerPort {
    val providerId: String

    suspend fun capabilities(): BrokerCapabilities
    suspend fun listAccounts(): List<BrokerAccount>
    suspend fun getAccountSnapshot(accountId: String): BrokerAccountSnapshot
    suspend fun listOrders(accountId: String, status: Set<BrokerOrderStatus> = emptySet()): List<BrokerOrder>
    suspend fun findOrderByClientOrderId(accountId: String, clientOrderId: String): BrokerOrder?
    suspend fun submitOrder(request: BrokerOrderRequest): BrokerOrderSubmission
    suspend fun cancelOrder(brokerOrderId: String): BrokerCancellationResult
    suspend fun replaceOrder(brokerOrderId: String, newLimitPrice: BigDecimal): BrokerReplaceResult
    suspend fun listExecutions(accountId: String, sinceEpochMillis: Long? = null): List<BrokerExecution>
    suspend fun reconcile(accountId: String): BrokerReconciliation
}

data class BrokerCapabilities(
    val paperTrading: Boolean,
    val liveTrading: Boolean,
    val supportsMarketOrders: Boolean,
    val supportsLimitOrders: Boolean,
    val supportsStopOrders: Boolean,
    val supportsFractionalQuantity: Boolean,
    val supportsOrderReplacement: Boolean,
    val supportedTimeInForce: Set<BrokerTimeInForce>,
    val supportedCurrencies: Set<String>,
    val supportedMarkets: Set<String>
)

data class BrokerAccount(
    val accountId: String,
    val displayName: String,
    val currency: String,
    val status: BrokerAccountStatus
)

enum class BrokerAccountStatus { ACTIVE, RESTRICTED, CLOSED, UNKNOWN }

data class BrokerBalance(
    val currency: String,
    val cash: BigDecimal,
    val buyingPower: BigDecimal,
    val unsettledCash: BigDecimal
)

data class BrokerPosition(
    val instrumentId: String,
    val quantity: BigDecimal,
    val availableQuantity: BigDecimal,
    val averageEntryPrice: BigDecimal,
    val currency: String
)

data class BrokerAccountSnapshot(
    val accountId: String,
    val observedAtEpochMillis: Long,
    val balances: List<BrokerBalance>,
    val positions: List<BrokerPosition>
)

data class BrokerOrderRequest(
    /** Stable client-generated idempotency key, reused for every retry. */
    val clientOrderId: String,
    val accountId: String,
    val instrumentId: String,
    val side: BrokerOrderSide,
    val orderType: BrokerOrderType,
    val quantity: BigDecimal,
    val limitPrice: BigDecimal? = null,
    val stopPrice: BigDecimal? = null,
    val currency: String,
    val timeInForce: BrokerTimeInForce
) {
    init {
        require(clientOrderId.isNotBlank()) { "clientOrderId must not be blank" }
        require(accountId.isNotBlank()) { "accountId must not be blank" }
        require(instrumentId.isNotBlank()) { "instrumentId must not be blank" }
        require(quantity.signum() > 0) { "quantity must be positive" }
        require(currency.matches(Regex("[A-Z]{3}"))) { "currency must be an uppercase three-letter code" }
        require((orderType == BrokerOrderType.LIMIT) == (limitPrice != null)) {
            "LIMIT orders require limitPrice and other order types must not provide it"
        }
        require((orderType == BrokerOrderType.STOP) == (stopPrice != null)) {
            "STOP orders require stopPrice and other order types must not provide it"
        }
        require(limitPrice == null || limitPrice.signum() > 0) { "limitPrice must be positive" }
        require(stopPrice == null || stopPrice.signum() > 0) { "stopPrice must be positive" }
    }
}

enum class BrokerOrderSide { BUY, SELL }
enum class BrokerOrderType { MARKET, LIMIT, STOP }
enum class BrokerTimeInForce { DAY, GOOD_TIL_CANCELLED, IMMEDIATE_OR_CANCEL, FILL_OR_KILL }

enum class BrokerOrderStatus {
    PENDING_SUBMISSION,
    ACCEPTED,
    PARTIALLY_FILLED,
    FILLED,
    PENDING_CANCEL,
    CANCELLED,
    REJECTED,
    EXPIRED,
    UNKNOWN
}

data class BrokerOrder(
    val brokerOrderId: String,
    val clientOrderId: String,
    val accountId: String,
    val instrumentId: String,
    val side: BrokerOrderSide,
    val orderType: BrokerOrderType,
    val quantity: BigDecimal,
    val filledQuantity: BigDecimal,
    val limitPrice: BigDecimal?,
    val stopPrice: BigDecimal?,
    val currency: String,
    val timeInForce: BrokerTimeInForce,
    val status: BrokerOrderStatus,
    val submittedAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val rejectionReason: String? = null
)

data class BrokerExecution(
    val executionId: String,
    val brokerOrderId: String,
    val accountId: String,
    val instrumentId: String,
    val side: BrokerOrderSide,
    val quantity: BigDecimal,
    val price: BigDecimal,
    val fee: BigDecimal,
    val currency: String,
    val executedAtEpochMillis: Long
)

sealed interface BrokerOrderSubmission {
    data class Accepted(val order: BrokerOrder) : BrokerOrderSubmission
    data class Rejected(val reason: BrokerError) : BrokerOrderSubmission
    /** The request may have reached the broker. Resolve by clientOrderId before retrying. */
    data class Unknown(val clientOrderId: String, val error: BrokerError) : BrokerOrderSubmission
}

sealed interface BrokerCancellationResult {
    data class Cancelled(val order: BrokerOrder) : BrokerCancellationResult
    data class Rejected(val order: BrokerOrder, val error: BrokerError) : BrokerCancellationResult
    data class Unknown(val brokerOrderId: String, val error: BrokerError) : BrokerCancellationResult
}

sealed interface BrokerReplaceResult {
    data class Replaced(val order: BrokerOrder) : BrokerReplaceResult
    data class Rejected(val order: BrokerOrder?, val error: BrokerError) : BrokerReplaceResult
}

data class BrokerError(
    val category: BrokerErrorCategory,
    val message: String,
    val providerCode: String? = null,
    val retryable: Boolean = category in setOf(
        BrokerErrorCategory.TRANSIENT_NETWORK,
        BrokerErrorCategory.RATE_LIMIT,
        BrokerErrorCategory.SERVICE_UNAVAILABLE
    )
)

enum class BrokerErrorCategory {
    AUTHENTICATION,
    AUTHORIZATION,
    RATE_LIMIT,
    TRANSIENT_NETWORK,
    SERVICE_UNAVAILABLE,
    NOT_FOUND,
    VALIDATION,
    UNSUPPORTED_OPERATION,
    IDEMPOTENCY_CONFLICT,
    PERMANENT
}

/** Query operations fail with a typed error; never convert an error to an empty account. */
class BrokerPortException(val error: BrokerError) : RuntimeException(error.message)

data class BrokerReconciliation(
    val accountId: String,
    val reconciledAtEpochMillis: Long,
    val snapshot: BrokerAccountSnapshot,
    val warnings: List<String>,
    val complete: Boolean
)
