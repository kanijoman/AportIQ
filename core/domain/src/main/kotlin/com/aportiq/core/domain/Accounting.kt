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
    val occurredAtEpochMillis: Long,
    val id: String = "",
    val reversesEventId: String? = null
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
 * Pure ledger projection. A compensating record repeats the original event's
 * economic fields and points to it through reversesEventId. Both records are
 * excluded from the effective ledger; the remaining history is replayed.
 *
 * Equal effective timestamps retain input order. Persistence must therefore
 * return rows in timestamp + insertion (rowid) order.
 */
object LedgerProjector {
    /** Precision used when exposing per-unit average cost. */
    const val AVERAGE_COST_SCALE = 16
    private val roundingMode = RoundingMode.HALF_EVEN

    fun project(events: List<LedgerEvent>): PortfolioSnapshot {
        val nonBlankIds = events.mapNotNull { it.id.takeIf(String::isNotBlank) }
        if (nonBlankIds.size != nonBlankIds.toSet().size) {
            throw LedgerException("Ledger event IDs must be unique")
        }

        val byId = events.filter { it.id.isNotBlank() }.associateBy { it.id }
        val reversalTargets = mutableSetOf<String>()
        val reversedIds = mutableSetOf<String>()

        events.filter { it.reversesEventId != null }.forEach { reversal ->
            val targetId = reversal.reversesEventId
                ?: throw LedgerException("Missing reversal target")
            if (reversal.id.isBlank() || targetId.isBlank() || reversal.id == targetId) {
                throw LedgerException("Reversal and target IDs are required and must differ")
            }
            val original = byId[targetId] ?: throw LedgerException("Unknown reversal target: $targetId")
            if (original.reversesEventId != null) {
                throw LedgerException("A reversal cannot reverse another reversal")
            }
            if (!reversalTargets.add(targetId)) {
                throw LedgerException("Event $targetId has already been reversed")
            }
            if (reversal.occurredAtEpochMillis < original.occurredAtEpochMillis) {
                throw LedgerException("Reversal cannot predate its original event")
            }
            if (reversal.type != original.type ||
                reversal.currency != original.currency ||
                reversal.cashAmount.compareTo(original.cashAmount) != 0 ||
                reversal.instrumentId != original.instrumentId ||
                reversal.quantity.compareTo(original.quantity) != 0 ||
                reversal.unitPrice.compareTo(original.unitPrice) != 0 ||
                reversal.fee.compareTo(original.fee) != 0
            ) {
                throw LedgerException("A compensating event must preserve the original economic fields")
            }
            reversedIds += targetId
            reversedIds += reversal.id
        }

        val effectiveEvents = events.filterNot { it.id.isNotBlank() && it.id in reversedIds }
        return projectEffective(effectiveEvents)
    }

    private fun projectEffective(events: List<LedgerEvent>): PortfolioSnapshot {
        val cash = mutableMapOf<String, BigDecimal>()
        data class MutablePosition(var quantity: BigDecimal, var cost: BigDecimal, val currency: String)
        val positions = mutableMapOf<String, MutablePosition>()

        events.sortedBy { it.occurredAtEpochMillis }.forEach { event ->
            require(event.currency.matches(Regex("[A-Z]{3}"))) { "Invalid currency: ${event.currency}" }
            require(event.fee >= BigDecimal.ZERO) { "Fee cannot be negative" }
            when (event.type) {
                LedgerType.DEPOSIT, LedgerType.WITHDRAWAL -> {
                    if (event.instrumentId != null ||
                        event.quantity.compareTo(BigDecimal.ZERO) != 0 ||
                        event.unitPrice.compareTo(BigDecimal.ZERO) != 0 ||
                        event.fee.compareTo(BigDecimal.ZERO) != 0
                    ) {
                        throw LedgerException("${event.type} cannot contain instrument, price, quantity or fee fields")
                    }
                    if (event.cashAmount.signum() == 0) throw LedgerException("Cash flow cannot be zero")
                    if (event.type == LedgerType.DEPOSIT && event.cashAmount.signum() < 0) throw LedgerException("Deposit must increase cash")
                    if (event.type == LedgerType.WITHDRAWAL && event.cashAmount.signum() > 0) throw LedgerException("Withdrawal must decrease cash")
                    val newCash = (cash[event.currency] ?: BigDecimal.ZERO).add(event.cashAmount)
                    if (newCash < BigDecimal.ZERO) throw LedgerException("Insufficient cash for withdrawal")
                    cash[event.currency] = newCash
                }
                LedgerType.BUY -> {
                    val id = event.instrumentId?.takeIf(String::isNotBlank)
                        ?: throw LedgerException("BUY requires instrument")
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
                    val id = event.instrumentId?.takeIf(String::isNotBlank)
                        ?: throw LedgerException("SELL requires instrument")
                    require(event.quantity > BigDecimal.ZERO && event.unitPrice > BigDecimal.ZERO) { "SELL quantity and price must be positive" }
                    val p = positions[id] ?: throw LedgerException("Cannot sell an unowned instrument")
                    if (p.quantity < event.quantity) throw LedgerException("Insufficient position quantity")
                    if (p.currency != event.currency) throw LedgerException("Currency mismatch")
                    val expected = event.quantity.multiply(event.unitPrice).subtract(event.fee)
                    if (expected < BigDecimal.ZERO) throw LedgerException("SELL fees exceed gross proceeds")
                    if (event.cashAmount.compareTo(expected) != 0) throw LedgerException("SELL cash movement does not match gross less fee")
                    cash[event.currency] = (cash[event.currency] ?: BigDecimal.ZERO).add(event.cashAmount)
                    val remaining = p.quantity.subtract(event.quantity)
                    val removedCost = if (remaining.signum() == 0) {
                        p.cost
                    } else {
                        p.cost.multiply(event.quantity).divide(p.quantity, AVERAGE_COST_SCALE, roundingMode)
                    }
                    p.quantity = remaining
                    p.cost = if (remaining.signum() == 0) BigDecimal.ZERO else p.cost.subtract(removedCost)
                    if (remaining.signum() == 0) positions.remove(id)
                }
            }
        }
        val immutablePositions = positions.mapValues { (id, p) ->
            Position(id, p.quantity, p.cost.divide(p.quantity, AVERAGE_COST_SCALE, roundingMode), p.currency)
        }
        return PortfolioSnapshot(cash.toMap(), immutablePositions)
    }
}
