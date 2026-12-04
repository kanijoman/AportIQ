package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.RoundingMode

enum class LedgerType { DEPOSIT, WITHDRAWAL, BUY, SELL }

data class LedgerEvent(
    val type: LedgerType,
    val currency: String,
    val cashAmount: BigDecimal,
    val instrumentId: String? = null,
    val quantity: BigDecimal = BigDecimal.ZERO,
    val unitPrice: BigDecimal = BigDecimal.ZERO,
    val fee: BigDecimal = BigDecimal.ZERO,
    val occurredAtEpochMillis: Long
)

data class Position(
    val instrumentId: String,
    val quantity: BigDecimal,
    val averageCost: BigDecimal,
    val currency: String
)

data class PortfolioSnapshot(
    val cashByCurrency: Map<String, BigDecimal>,
    val positions: Map<String, Position>
)

class LedgerException(message: String) : IllegalArgumentException(message)

/**
 * Pure deterministic ledger projection. cashAmount is the signed cash movement:
 * positive for deposits/sales, negative for withdrawals/purchases.
 * BUY cashAmount must equal -(quantity * unitPrice + fee); SELL cashAmount
 * must equal quantity * unitPrice - fee.
 *
 * Kotlin's stable sort preserves the caller's order for equal timestamps.
 * The Room query supplies a persistent ID tie-breaker before mapping events.
 */
object LedgerProjector {
    fun project(events: List<LedgerEvent>): PortfolioSnapshot {
        val cash = mutableMapOf<String, BigDecimal>()
        data class MutablePosition(var quantity: BigDecimal, var cost: BigDecimal, val currency: String)
        val positions = mutableMapOf<String, MutablePosition>()

        events.sortedBy { it.occurredAtEpochMillis }.forEach { event ->
            require(event.currency.matches(Regex("[A-Z]{3}"))) { "Invalid currency: ${event.currency}" }
            require(event.fee >= BigDecimal.ZERO) { "Fee cannot be negative" }
            when (event.type) {
                LedgerType.DEPOSIT, LedgerType.WITHDRAWAL -> {
                    if (event.cashAmount.signum() == 0) throw LedgerException("Cash flow cannot be zero")
                    if (event.type == LedgerType.DEPOSIT && event.cashAmount.signum() < 0) throw LedgerException("Deposit must increase cash")
                    if (event.type == LedgerType.WITHDRAWAL && event.cashAmount.signum() > 0) throw LedgerException("Withdrawal must decrease cash")
                    val newCash = (cash[event.currency] ?: BigDecimal.ZERO).add(event.cashAmount)
                    if (newCash < BigDecimal.ZERO) throw LedgerException("Insufficient cash for withdrawal")
                    cash[event.currency] = newCash
                }
                LedgerType.BUY -> {
                    val id = event.instrumentId ?: throw LedgerException("BUY requires instrument")
                    require(event.quantity > BigDecimal.ZERO && event.unitPrice > BigDecimal.ZERO) { "BUY quantity and price must be positive" }
                    val expected = event.quantity.multiply(event.unitPrice).add(event.fee).negate()
                    if (event.cashAmount.compareTo(expected) != 0) throw LedgerException("BUY cash movement does not match gross plus fee")
                    val currentCash = cash[event.currency] ?: BigDecimal.ZERO
                    if (currentCash.add(event.cashAmount) < BigDecimal.ZERO) throw LedgerException("Insufficient cash")
                    cash[event.currency] = currentCash.add(event.cashAmount)
                    val p = positions[id]
                    if (p != null && p.currency != event.currency) throw LedgerException("Mixed currencies for instrument position")
                    val oldQty = p?.quantity ?: BigDecimal.ZERO
                    val oldCost = p?.cost ?: BigDecimal.ZERO
                    positions[id] = MutablePosition(oldQty.add(event.quantity), oldCost.add(event.quantity.multiply(event.unitPrice)).add(event.fee), event.currency)
                }
                LedgerType.SELL -> {
                    val id = event.instrumentId ?: throw LedgerException("SELL requires instrument")
                    require(event.quantity > BigDecimal.ZERO && event.unitPrice > BigDecimal.ZERO) { "SELL quantity and price must be positive" }
                    val p = positions[id] ?: throw LedgerException("Cannot sell an unowned instrument")
                    if (p.quantity < event.quantity) throw LedgerException("Insufficient position quantity")
                    if (p.currency != event.currency) throw LedgerException("Currency mismatch")
                    val expected = event.quantity.multiply(event.unitPrice).subtract(event.fee)
                    if (expected < BigDecimal.ZERO) throw LedgerException("SELL fees exceed gross proceeds")
                    if (event.cashAmount.compareTo(expected) != 0) throw LedgerException("SELL cash movement does not match gross less fee")
                    cash[event.currency] = (cash[event.currency] ?: BigDecimal.ZERO).add(event.cashAmount)
                    val remaining = p.quantity.subtract(event.quantity)
                    val removedCost = p.cost.multiply(event.quantity).divide(p.quantity, 16, RoundingMode.HALF_EVEN)
                    p.quantity = remaining
                    p.cost = if (remaining.signum() == 0) BigDecimal.ZERO else p.cost.subtract(removedCost)
                    if (remaining.signum() == 0) positions.remove(id)
                }
            }
        }
        val immutablePositions = positions.mapValues { (id, p) ->
            Position(id, p.quantity, p.cost.divide(p.quantity, 16, RoundingMode.HALF_EVEN), p.currency)
        }
        return PortfolioSnapshot(cash.toMap(), immutablePositions)
    }
}
