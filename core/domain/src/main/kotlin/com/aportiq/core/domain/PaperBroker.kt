package com.aportiq.core.domain

import java.math.BigDecimal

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
    val sessionClosesAtEpochMillis: Long
)

fun interface PaperMarketDataSource {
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

data class PaperExecutionPolicy(
    val maxQuoteAgeMillis: Long,
    val slippageBps: BigDecimal,
    val fixedFee: BigDecimal,
    val proportionalFeeRate: BigDecimal
)

class PaperBroker(
    accounts: List<PaperBrokerAccountConfig>,
    private val marketDataSource: PaperMarketDataSource,
    private val policy: PaperExecutionPolicy,
    private val now: () -> Long
) : BrokerPort {
    override val providerId: String = "aportiq-paper"

    override suspend fun capabilities(): BrokerCapabilities =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun listAccounts(): List<BrokerAccount> =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun getAccountSnapshot(accountId: String): BrokerAccountSnapshot =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun listOrders(accountId: String, status: Set<BrokerOrderStatus>): List<BrokerOrder> =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun findOrderByClientOrderId(accountId: String, clientOrderId: String): BrokerOrder? =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun submitOrder(request: BrokerOrderRequest): BrokerOrderSubmission =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun cancelOrder(brokerOrderId: String): BrokerCancellationResult =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun replaceOrder(brokerOrderId: String, newLimitPrice: BigDecimal): BrokerReplaceResult =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun listExecutions(accountId: String, sinceEpochMillis: Long?): List<BrokerExecution> =
        throw UnsupportedOperationException("Paper broker is not implemented")

    override suspend fun reconcile(accountId: String): BrokerReconciliation =
        throw UnsupportedOperationException("Paper broker is not implemented")

    suspend fun processPendingOrders(): List<BrokerOrder> =
        throw UnsupportedOperationException("Paper broker is not implemented")

    suspend fun expireDayOrders(atEpochMillis: Long): List<BrokerOrder> =
        throw UnsupportedOperationException("Paper broker is not implemented")
}
