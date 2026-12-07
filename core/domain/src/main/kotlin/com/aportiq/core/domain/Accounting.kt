package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.RoundingMode

enum class LedgerType { DEPOSIT, WITHDRAWAL, BUY, SELL, TRANSFER_OUT, TRANSFER_IN }

enum class AccountAttribution { ACCOUNT, PORTFOLIO, LEGACY_UNATTRIBUTED }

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
    val reversesEventId: String? = null,
    val brokerAccountId: String? = null,
    val accountAttribution: AccountAttribution = AccountAttribution.LEGACY_UNATTRIBUTED,
    val transferId: String? = null,
    val reversesTransferId: String? = null,
    val listingId: String? = null
)

data class Position(
    val instrumentId: String,
    val quantity: BigDecimal,
    val averageCost: BigDecimal,
    val currency: String,
    val listingId: String? = null
)

data class PortfolioSnapshot(
    val cashByCurrency: Map<String, BigDecimal>,
    val positions: Map<String, Position>
)

data class PortfolioProjection(
    val consolidated: PortfolioSnapshot,
    val accounts: Map<String, PortfolioSnapshot>,
    val cashByCurrencyAtPortfolioLevel: Map<String, BigDecimal>,
    val cashByCurrencyLegacyUnattributed: Map<String, BigDecimal>
)

class LedgerException(message: String) : IllegalArgumentException(message)

/**
 * Pure ledger projection. Ordinary event reversals exclude the original and
 * compensating event from the effective ledger. Transfer corrections are
 * represented by a new inverse transfer pair and remain in the replayed history.
 *
 * Equal effective timestamps retain input order. Persistence must therefore
 * return rows in timestamp + insertion (rowid) order.
 */
object LedgerProjector {
    /** Precision used when exposing per-unit average cost. */
    const val AVERAGE_COST_SCALE = 16
    private val roundingMode = RoundingMode.HALF_EVEN

    /** Backwards-compatible consolidated projection. */
    fun project(events: List<LedgerEvent>): PortfolioSnapshot =
        projectDetailed(events).consolidated

    /**
     * Projects one portfolio ledger into consolidated, per-account, explicitly
     * portfolio-level and legacy-unattributed views.
     *
     * The caller supplies events from exactly one portfolio. Account membership
     * (portfolioId, brokerAccountId) is a persistence/domain-service concern and
     * must be checked before this pure projection is called.
     */
    fun projectDetailed(events: List<LedgerEvent>): PortfolioProjection {
        validateUniqueIds(events)
        validateAttribution(events)
        validateTransferPairs(events)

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
            if (original.type == LedgerType.TRANSFER_IN || original.type == LedgerType.TRANSFER_OUT) {
                throw LedgerException("A transfer leg cannot be reversed individually")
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
                reversal.fee.compareTo(original.fee) != 0 ||
                reversal.brokerAccountId != original.brokerAccountId ||
                reversal.accountAttribution != original.accountAttribution ||
                reversal.listingId != original.listingId
            ) {
                throw LedgerException("A compensating event must preserve the original economic and attribution fields")
            }
            reversedIds += targetId
            reversedIds += reversal.id
        }

        val effectiveEvents = events.filterNot { it.id.isNotBlank() && it.id in reversedIds }

        val accountIds = effectiveEvents
            .filter { it.accountAttribution == AccountAttribution.ACCOUNT }
            .mapNotNull { it.brokerAccountId }
            .toSortedSet()
        val accountSnapshots = accountIds.associateWith { accountId ->
            projectEffective(effectiveEvents.filter {
                it.accountAttribution == AccountAttribution.ACCOUNT && it.brokerAccountId == accountId
            })
        }

        val portfolioLevelCash = projectEffective(effectiveEvents.filter {
            it.accountAttribution == AccountAttribution.PORTFOLIO
        }).cashByCurrency
        val legacySnapshot = projectEffective(effectiveEvents.filter {
            it.accountAttribution == AccountAttribution.LEGACY_UNATTRIBUTED
        })
        val legacyCash = legacySnapshot.cashByCurrency

        // Trades are replayed per account above. Consolidation must aggregate the
        // remaining positions, not replay account-specific sells against one
        // synthetic portfolio position.
        val consolidatedCash = projectEffective(effectiveEvents).cashByCurrency
        val consolidated = PortfolioSnapshot(
            cashByCurrency = consolidatedCash,
            positions = consolidatePositions(accountSnapshots.values + legacySnapshot)
        )

        validateCashReconciliation(consolidated.cashByCurrency, accountSnapshots, portfolioLevelCash, legacyCash)

        return PortfolioProjection(
            consolidated = consolidated,
            accounts = accountSnapshots,
            cashByCurrencyAtPortfolioLevel = portfolioLevelCash,
            cashByCurrencyLegacyUnattributed = legacyCash
        )
    }

    private fun validateUniqueIds(events: List<LedgerEvent>) {
        val nonBlankIds = events.mapNotNull { it.id.takeIf(String::isNotBlank) }
        if (nonBlankIds.size != nonBlankIds.toSet().size) {
            throw LedgerException("Ledger event IDs must be unique")
        }
    }

    private fun validateAttribution(events: List<LedgerEvent>) {
        events.forEach { event ->
            when (event.accountAttribution) {
                AccountAttribution.ACCOUNT -> {
                    if (event.brokerAccountId.isNullOrBlank()) {
                        throw LedgerException("${event.type} with ACCOUNT attribution requires a broker account")
                    }
                }
                AccountAttribution.PORTFOLIO -> {
                    if (event.brokerAccountId != null) {
                        throw LedgerException("PORTFOLIO attribution cannot reference a broker account")
                    }
                    if (event.type != LedgerType.DEPOSIT && event.type != LedgerType.WITHDRAWAL) {
                        throw LedgerException("Only DEPOSIT/WITHDRAWAL can use PORTFOLIO attribution")
                    }
                }
                AccountAttribution.LEGACY_UNATTRIBUTED -> {
                    if (event.brokerAccountId != null) {
                        throw LedgerException("LEGACY_UNATTRIBUTED events cannot reference a broker account")
                    }
                }
            }

            val isTrade = event.type == LedgerType.BUY || event.type == LedgerType.SELL
            if (event.listingId != null && !isTrade) {
                throw LedgerException("Only BUY/SELL events can reference a listing")
            }
            if (event.listingId != null && event.listingId.isBlank()) {
                throw LedgerException("Listing ID cannot be blank")
            }

            val isTransfer = event.type == LedgerType.TRANSFER_IN || event.type == LedgerType.TRANSFER_OUT
            if (isTransfer) {
                if (event.accountAttribution != AccountAttribution.ACCOUNT) {
                    throw LedgerException("Transfers require ACCOUNT attribution")
                }
                if (event.transferId.isNullOrBlank()) {
                    throw LedgerException("Transfers require a transfer ID")
                }
                if (event.reversesEventId != null) {
                    throw LedgerException("A transfer leg cannot use an individual event reversal")
                }
                if (event.reversesTransferId == event.transferId) {
                    throw LedgerException("A transfer cannot correct itself")
                }
            } else if (event.transferId != null || event.reversesTransferId != null) {
                throw LedgerException("Only transfer events can contain transfer references")
            }
        }
    }

    private fun validateTransferPairs(events: List<LedgerEvent>) {
        val transfers = events.filter { it.type == LedgerType.TRANSFER_IN || it.type == LedgerType.TRANSFER_OUT }
        transfers.groupBy { it.transferId }.forEach { (transferId, legs) ->
            if (transferId.isNullOrBlank() || legs.size != 2) {
                throw LedgerException("Transfer $transferId must contain exactly two legs")
            }
            val outgoing = legs.singleOrNull { it.type == LedgerType.TRANSFER_OUT }
                ?: throw LedgerException("Transfer $transferId must contain one TRANSFER_OUT")
            val incoming = legs.singleOrNull { it.type == LedgerType.TRANSFER_IN }
                ?: throw LedgerException("Transfer $transferId must contain one TRANSFER_IN")

            if (outgoing.id.isBlank() || incoming.id.isBlank() || outgoing.id == incoming.id) {
                throw LedgerException("Transfer legs require distinct non-blank event IDs")
            }
            if (outgoing.brokerAccountId == incoming.brokerAccountId) {
                throw LedgerException("Transfer must connect two different broker accounts")
            }
            if (outgoing.currency != incoming.currency ||
                outgoing.occurredAtEpochMillis != incoming.occurredAtEpochMillis ||
                outgoing.cashAmount.abs().compareTo(incoming.cashAmount.abs()) != 0
            ) {
                throw LedgerException("Transfer legs must match currency, effective timestamp and absolute amount")
            }
            if (outgoing.cashAmount.signum() >= 0 || incoming.cashAmount.signum() <= 0) {
                throw LedgerException("Transfer out must be negative and transfer in must be positive")
            }
            validateTransferFields(outgoing)
            validateTransferFields(incoming)
        }

        val byTransferId = transfers.groupBy { it.transferId!! }
        val correctedTargets = mutableSetOf<String>()
        byTransferId.values.filter { it.first().reversesTransferId != null }.forEach { correctionLegs ->
            val targetId = correctionLegs.first().reversesTransferId
                ?: throw LedgerException("Transfer correction target is required")
            if (correctionLegs.any { it.reversesTransferId != targetId }) {
                throw LedgerException("Both correction legs must reference the same original transfer")
            }
            if (!correctedTargets.add(targetId)) {
                throw LedgerException("Transfer $targetId has already been corrected")
            }
            val originalLegs = byTransferId[targetId]
                ?: throw LedgerException("Unknown transfer correction target: $targetId")
            if (originalLegs.any { it.reversesTransferId != null }) {
                throw LedgerException("A transfer correction cannot correct another correction")
            }
            val originalOut = originalLegs.single { it.type == LedgerType.TRANSFER_OUT }
            val originalIn = originalLegs.single { it.type == LedgerType.TRANSFER_IN }
            val correctionOut = correctionLegs.single { it.type == LedgerType.TRANSFER_OUT }
            val correctionIn = correctionLegs.single { it.type == LedgerType.TRANSFER_IN }

            if (correctionOut.brokerAccountId != originalIn.brokerAccountId ||
                correctionIn.brokerAccountId != originalOut.brokerAccountId ||
                correctionOut.currency != originalOut.currency ||
                correctionIn.currency != originalIn.currency ||
                correctionOut.cashAmount.compareTo(originalIn.cashAmount.negate()) != 0 ||
                correctionIn.cashAmount.compareTo(originalOut.cashAmount.negate()) != 0
            ) {
                throw LedgerException("A transfer correction must reverse the original accounts and amounts")
            }
            val originalTimestamp = maxOf(originalOut.occurredAtEpochMillis, originalIn.occurredAtEpochMillis)
            if (correctionOut.occurredAtEpochMillis < originalTimestamp) {
                throw LedgerException("A transfer correction cannot predate its original transfer")
            }
        }
    }

    private fun validateTransferFields(event: LedgerEvent) {
        if (event.instrumentId != null || event.listingId != null ||
            event.quantity.compareTo(BigDecimal.ZERO) != 0 ||
            event.unitPrice.compareTo(BigDecimal.ZERO) != 0 ||
            event.fee.compareTo(BigDecimal.ZERO) != 0
        ) {
            throw LedgerException("Transfers cannot contain instrument, quantity, price or fee fields")
        }
    }

    private fun validateCashReconciliation(
        consolidated: Map<String, BigDecimal>,
        accounts: Map<String, PortfolioSnapshot>,
        portfolioLevel: Map<String, BigDecimal>,
        legacy: Map<String, BigDecimal>
    ) {
        val currencies = consolidated.keys + portfolioLevel.keys + legacy.keys +
            accounts.values.flatMap { it.cashByCurrency.keys }
        currencies.forEach { currency ->
            val accountTotal = accounts.values.fold(BigDecimal.ZERO) { total, snapshot ->
                total.add(snapshot.cashByCurrency[currency] ?: BigDecimal.ZERO)
            }
            val attributedTotal = accountTotal
                .add(portfolioLevel[currency] ?: BigDecimal.ZERO)
                .add(legacy[currency] ?: BigDecimal.ZERO)
            if (attributedTotal.compareTo(consolidated[currency] ?: BigDecimal.ZERO) != 0) {
                throw LedgerException("Cash attribution does not reconcile for $currency")
            }
        }
    }

    private fun positionKey(instrumentId: String, listingId: String?): String =
        listingId?.let { "listing:$it" } ?: instrumentId

    private fun consolidatePositions(snapshots: Collection<PortfolioSnapshot>): Map<String, Position> {
        data class Aggregate(
            val instrumentId: String,
            val listingId: String?,
            val currency: String,
            var quantity: BigDecimal,
            var totalCost: BigDecimal
        )

        val aggregates = mutableMapOf<String, Aggregate>()
        snapshots.flatMap { it.positions.values }.forEach { position ->
            val key = positionKey(position.instrumentId, position.listingId)
            val aggregate = aggregates[key]
            if (aggregate != null && aggregate.currency != position.currency) {
                throw LedgerException("Mixed currencies for instrument position")
            }
            if (aggregate == null) {
                aggregates[key] = Aggregate(
                    instrumentId = position.instrumentId,
                    listingId = position.listingId,
                    currency = position.currency,
                    quantity = position.quantity,
                    totalCost = position.quantity.multiply(position.averageCost)
                )
            } else {
                aggregate.quantity = aggregate.quantity.add(position.quantity)
                aggregate.totalCost = aggregate.totalCost.add(position.quantity.multiply(position.averageCost))
            }
        }

        return aggregates.mapValues { (_, aggregate) ->
            Position(
                instrumentId = aggregate.instrumentId,
                quantity = aggregate.quantity,
                averageCost = aggregate.totalCost.divide(aggregate.quantity, AVERAGE_COST_SCALE, roundingMode),
                currency = aggregate.currency,
                listingId = aggregate.listingId
            )
        }
    }

    private fun projectEffective(events: List<LedgerEvent>): PortfolioSnapshot {
        val cash = mutableMapOf<String, BigDecimal>()
        data class MutablePosition(
            val instrumentId: String,
            val listingId: String?,
            var quantity: BigDecimal,
            var cost: BigDecimal,
            val currency: String
        )
        val positions = mutableMapOf<String, MutablePosition>()

        events.sortedBy { it.occurredAtEpochMillis }.forEach { event ->
            require(event.currency.matches(Regex("[A-Z]{3}"))) { "Invalid currency: ${event.currency}" }
            require(event.fee >= BigDecimal.ZERO) { "Fee cannot be negative" }
            when (event.type) {
                LedgerType.DEPOSIT, LedgerType.WITHDRAWAL -> {
                    if (event.instrumentId != null || event.listingId != null ||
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
                LedgerType.TRANSFER_OUT, LedgerType.TRANSFER_IN -> {
                    val currentCash = cash[event.currency] ?: BigDecimal.ZERO
                    val newCash = currentCash.add(event.cashAmount)
                    if (newCash < BigDecimal.ZERO) throw LedgerException("Insufficient account cash for transfer out")
                    cash[event.currency] = newCash
                }
                LedgerType.BUY -> {
                    val instrumentId = event.instrumentId?.takeIf(String::isNotBlank)
                        ?: throw LedgerException("BUY requires instrument")
                    val id = positionKey(instrumentId, event.listingId)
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
                    positions[id] = MutablePosition(
                        instrumentId = instrumentId,
                        listingId = event.listingId,
                        quantity = oldQty.add(event.quantity),
                        cost = oldCost.add(event.quantity.multiply(event.unitPrice)).add(event.fee),
                        currency = event.currency
                    )
                }
                LedgerType.SELL -> {
                    val instrumentId = event.instrumentId?.takeIf(String::isNotBlank)
                        ?: throw LedgerException("SELL requires instrument")
                    val id = positionKey(instrumentId, event.listingId)
                    require(event.quantity > BigDecimal.ZERO && event.unitPrice > BigDecimal.ZERO) { "SELL quantity and price must be positive" }
                    val p = positions[id] ?: throw LedgerException("Cannot sell an unowned instrument listing")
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
        val immutablePositions = positions.mapValues { (_, p) ->
            val key = positionKey(p.instrumentId, p.listingId)
            key to Position(
                p.instrumentId,
                p.quantity,
                p.cost.divide(p.quantity, AVERAGE_COST_SCALE, roundingMode),
                p.currency,
                p.listingId
            )
        }.values.associate { it }
        return PortfolioSnapshot(cash.toMap(), immutablePositions)
    }
}
