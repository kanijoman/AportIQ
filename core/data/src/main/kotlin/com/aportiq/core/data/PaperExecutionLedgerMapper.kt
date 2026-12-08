package com.aportiq.core.data

import com.aportiq.core.domain.BrokerExecution
import com.aportiq.core.domain.BrokerOrderSide
import java.math.BigDecimal

/**
 * Deterministic accounting translation for one broker fill.
 *
 * The mapper deliberately does not write to Room: callers must append the
 * returned event in the same Room transaction that records the execution.
 */
object PaperExecutionLedgerMapper {
    fun toLedgerEvent(
        execution: BrokerExecution,
        portfolioId: String,
        listingId: String
    ): LedgerEventEntity {
        require(portfolioId.isNotBlank()) { "Portfolio ID is required" }
        require(listingId.isNotBlank()) { "Listing ID is required" }
        require(execution.executionId.isNotBlank()) { "Execution ID is required" }
        require(execution.accountId.isNotBlank()) { "Broker account ID is required" }
        require(execution.instrumentId.isNotBlank()) { "Instrument ID is required" }
        require(execution.currency.matches(Regex("[A-Z]{3}"))) { "Execution currency is invalid" }
        require(execution.executedAtEpochMillis >= 0L) { "Execution timestamp cannot be negative" }
        require(execution.quantity.signum() > 0) { "Execution quantity must be positive" }
        require(execution.price.signum() > 0) { "Execution price must be positive" }
        require(execution.fee.signum() >= 0) { "Execution fee cannot be negative" }

        val gross = execution.quantity.multiply(execution.price)
        val cash = when (execution.side) {
            BrokerOrderSide.BUY -> gross.add(execution.fee).negate()
            BrokerOrderSide.SELL -> gross.subtract(execution.fee)
        }
        require(cash.signum() != 0) { "Execution net cash amount must be non-zero" }
        require(execution.side != BrokerOrderSide.SELL || cash.signum() > 0) {
            "Sell fee cannot exceed gross proceeds"
        }

        return LedgerEventEntity(
            id = "paper-fill-${execution.executionId}",
            portfolioId = portfolioId,
            instrumentId = execution.instrumentId,
            listingId = listingId,
            type = execution.side.name,
            currency = execution.currency,
            quantity = execution.quantity.toPlainString(),
            unitPrice = execution.price.toPlainString(),
            fee = execution.fee.toPlainString(),
            cashAmount = cash.stripTrailingZeros().toPlainString(),
            occurredAtEpochMillis = execution.executedAtEpochMillis,
            brokerAccountId = execution.accountId,
            accountAttribution = "ACCOUNT"
        )
    }
}
