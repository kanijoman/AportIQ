package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext

enum class BacktestPriceBasis { RAW_OPEN }
enum class BacktestUniverseBasis { POINT_IN_TIME_MEMBERSHIP, CURRENT_CONSTITUENTS, STATIC_UNVERIFIED }

data class BacktestUniverseMembership(
    val membershipId: String,
    val instrumentId: String,
    val listingId: String,
    val validFromEpochMillis: Long,
    val validUntilEpochMillis: Long?,
    val availableAtEpochMillis: Long
) {
    init {
        require(membershipId.isNotBlank() && instrumentId.isNotBlank() && listingId.isNotBlank())
        require(validFromEpochMillis >= 0L && availableAtEpochMillis >= 0L)
        require(validUntilEpochMillis == null || validUntilEpochMillis > validFromEpochMillis)
    }

    fun isActiveAndKnownAt(timestamp: Long): Boolean =
        timestamp >= validFromEpochMillis &&
            (validUntilEpochMillis == null || timestamp < validUntilEpochMillis) &&
            availableAtEpochMillis <= timestamp
}

data class BacktestDatasetManifest(
    val datasetId: String,
    val version: String,
    val providerId: String,
    val universeVersion: String,
    val capturedAtEpochMillis: Long,
    val priceBasis: BacktestPriceBasis,
    /** Stable fingerprint supplied by the immutable dataset publisher. */
    val contentFingerprint: String,
    val universeBasis: BacktestUniverseBasis = BacktestUniverseBasis.STATIC_UNVERIFIED,
    val universeCoverageStartAtEpochMillis: Long? = null,
    /** Exclusive end of complete point-in-time universe history. */
    val universeCoverageEndExclusiveEpochMillis: Long? = null
) {
    init {
        require(datasetId.isNotBlank() && version.isNotBlank()) { "Dataset identity and version are required" }
        require(providerId.isNotBlank() && universeVersion.isNotBlank()) { "Dataset provenance is required" }
        require(capturedAtEpochMillis >= 0L) { "Dataset capture timestamp is invalid" }
        require(contentFingerprint.isNotBlank()) { "Dataset content fingerprint is required" }
        require((universeCoverageStartAtEpochMillis == null) == (universeCoverageEndExclusiveEpochMillis == null)) {
            "Universe coverage start and end must be provided together"
        }
        if (universeCoverageStartAtEpochMillis != null && universeCoverageEndExclusiveEpochMillis != null) {
            require(universeCoverageStartAtEpochMillis >= 0L &&
                universeCoverageEndExclusiveEpochMillis > universeCoverageStartAtEpochMillis &&
                universeCoverageEndExclusiveEpochMillis <= capturedAtEpochMillis) {
                "Universe coverage window is invalid or extends beyond dataset capture time"
            }
        }
        if (universeBasis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP) {
            require(universeCoverageStartAtEpochMillis != null && universeCoverageEndExclusiveEpochMillis != null) {
                "Point-in-time universe basis requires explicit coverage boundaries"
            }
        }
    }
}
data class BacktestPriceBar(
    val instrumentId: String,
    val listingId: String,
    val currency: String,
    val openAtEpochMillis: Long,
    /** Timestamp at which this exact open-price observation became available. */
    val availableAtEpochMillis: Long,
    val openPrice: BigDecimal,
    val availableQuantity: BigDecimal
)

sealed interface BacktestCorporateAction {
    val actionId: String
    val instrumentId: String
    val listingId: String
    val currency: String
    val effectiveAtEpochMillis: Long
    val availableAtEpochMillis: Long
}
data class BacktestStockSplit(
    override val actionId: String, override val instrumentId: String, override val listingId: String,
    override val currency: String, override val effectiveAtEpochMillis: Long,
    override val availableAtEpochMillis: Long, val newSharesPerOldShare: BigDecimal
) : BacktestCorporateAction {
    init {
        require(actionId.isNotBlank() && instrumentId.isNotBlank() && listingId.isNotBlank())
        require(currency.matches(Regex("[A-Z]{3}")))
        require(effectiveAtEpochMillis >= 0L && availableAtEpochMillis >= 0L)
        require(newSharesPerOldShare.signum() > 0 && newSharesPerOldShare.compareTo(BigDecimal.ONE) != 0)
    }
}
data class BacktestCashDividend(
    override val actionId: String, override val instrumentId: String, override val listingId: String,
    override val currency: String, override val effectiveAtEpochMillis: Long,
    override val availableAtEpochMillis: Long, val payableAtEpochMillis: Long,
    val amountPerShare: BigDecimal
) : BacktestCorporateAction {
    init {
        require(actionId.isNotBlank() && instrumentId.isNotBlank() && listingId.isNotBlank())
        require(currency.matches(Regex("[A-Z]{3}")))
        require(effectiveAtEpochMillis >= 0L && availableAtEpochMillis >= 0L)
        require(payableAtEpochMillis >= effectiveAtEpochMillis) {
            "Dividend payment cannot precede its ex-date"
        }
        require(amountPerShare.signum() > 0)
    }
}

data class BacktestDelistingSettlement(
    override val actionId: String,
    override val instrumentId: String,
    override val listingId: String,
    override val currency: String,
    override val effectiveAtEpochMillis: Long,
    override val availableAtEpochMillis: Long,
    val settlementPrice: BigDecimal
) : BacktestCorporateAction {
    init {
        require(actionId.isNotBlank() && instrumentId.isNotBlank() && listingId.isNotBlank())
        require(currency.matches(Regex("[A-Z]{3}")))
        require(effectiveAtEpochMillis >= 0L && availableAtEpochMillis >= 0L)
        require(settlementPrice.signum() > 0)
    }
}

data class BacktestDataset(
    val manifest: BacktestDatasetManifest,
    val bars: List<BacktestPriceBar>,
    val corporateActions: List<BacktestCorporateAction> = emptyList(),
    val universeMembership: List<BacktestUniverseMembership> = emptyList()
)


enum class BacktestSide { BUY, SELL }

data class BacktestTradeIntent(
    val intentId: String,
    val signalId: String,
    val instrumentId: String,
    val listingId: String,
    val side: BacktestSide,
    val quantity: BigDecimal,
    val generatedAtEpochMillis: Long
)

/**
 * Same convention as [FxObservation]: 1 [baseCurrency] = [rate] [quoteCurrency] (an ECB EUR/USD
 * quote is `("EUR", "USD", 1.17)`). The engine converts in whichever direction it needs, so a
 * rate is never silently inverted.
 */
data class BacktestFxRate(
    val baseCurrency: String,
    val quoteCurrency: String,
    val rate: BigDecimal,
    val observedAtEpochMillis: Long,
    val availableAtEpochMillis: Long
) {
    /** Units of [to] per one unit of [from]; null when this rate does not link the two currencies. */
    fun unitsOfPerUnit(from: String, to: String, mathContext: MathContext): BigDecimal? = when {
        baseCurrency == from && quoteCurrency == to -> rate
        baseCurrency == to && quoteCurrency == from -> BigDecimal.ONE.divide(rate, mathContext)
        else -> null
    }

    fun links(a: String, b: String): Boolean =
        (baseCurrency == a && quoteCurrency == b) || (baseCurrency == b && quoteCurrency == a)
}

data class BacktestCostModel(
    val fixedCommission: BigDecimal,
    val proportionalCommissionRate: BigDecimal,
    /** Full quoted spread in basis points; half is charged on each side. */
    val spreadBasisPoints: BigDecimal,
    val slippageBasisPoints: BigDecimal
) {
    init {
        require(fixedCommission.signum() >= 0) { "Fixed commission cannot be negative" }
        require(proportionalCommissionRate.signum() >= 0) { "Commission rate cannot be negative" }
        require(spreadBasisPoints.signum() >= 0 && slippageBasisPoints.signum() >= 0) {
            "Spread and slippage cannot be negative"
        }
    }
}

data class BacktestRunRequest(
    val runId: String,
    val baseCurrency: String,
    val startAtEpochMillis: Long,
    val endAtEpochMillis: Long,
    val initialCash: BigDecimal,
    val intents: List<BacktestTradeIntent>,
    val fxRates: List<BacktestFxRate>,
    val costs: BacktestCostModel,
    /** Maximum permitted age of the final market observation at the backtest end. */
    /** Maximum permitted age of the final market-price observation at the backtest end. */
    val maxValuationPriceAgeMillis: Long,
    /** Maximum permitted age of the final FX observation at the backtest end. */
    val maxValuationFxAgeMillis: Long,
    val maxCorporateActionFxAgeMillis: Long = maxValuationFxAgeMillis,
    /** Require complete point-in-time membership history; otherwise results carry survivorship risk. */
    val requirePointInTimeUniverse: Boolean = false
) {
    init {
        require(runId.isNotBlank()) { "Backtest run ID is required" }
        require(baseCurrency.matches(Regex("[A-Z]{3}"))) { "Invalid backtest base currency" }
        require(startAtEpochMillis >= 0L && endAtEpochMillis > startAtEpochMillis) {
            "Backtest time range is invalid"
        }
        require(initialCash.signum() >= 0) { "Initial cash cannot be negative" }
        require(maxValuationPriceAgeMillis >= 0L) { "Maximum valuation price age cannot be negative" }
        require(maxValuationFxAgeMillis >= 0L) { "Maximum valuation FX age cannot be negative" }
        require(maxCorporateActionFxAgeMillis >= 0L) { "Maximum corporate-action FX age cannot be negative" }
    }
}

data class BacktestFill(
    val intentId: String,
    val signalId: String,
    val instrumentId: String,
    val listingId: String,
    val side: BacktestSide,
    val filledAtEpochMillis: Long,
    val quantity: BigDecimal,
    val executionPrice: BigDecimal,
    val fxRate: BigDecimal,
    val grossValueBase: BigDecimal,
    val commissionBase: BigDecimal,
    val executionCostBase: BigDecimal,
    val totalCostsBase: BigDecimal
)

data class BacktestPosition(
    val instrumentId: String,
    val listingId: String,
    val quantity: BigDecimal,
    /** Remaining acquisition cost in portfolio base currency, including buy commissions. */
    val costBasisBase: BigDecimal,
    val currency: String = "USD"
) {
    init {
        require(instrumentId.isNotBlank() && listingId.isNotBlank() && currency.matches(Regex("[A-Z]{3}")))
        require(quantity.signum() > 0 && costBasisBase.signum() >= 0)
    }
}

data class BacktestPositionValuation(
    val instrumentId: String,
    val listingId: String,
    val currency: String,
    val quantity: BigDecimal,
    val price: BigDecimal,
    val priceAtEpochMillis: Long,
    val fxRate: BigDecimal,
    val marketValueBase: BigDecimal
)

enum class BacktestCorporateActionType { STOCK_SPLIT, CASH_DIVIDEND, DELISTING_SETTLEMENT }
data class BacktestCorporateActionEffect(
    val actionId: String, val actionType: BacktestCorporateActionType, val instrumentId: String,
    val listingId: String, val currency: String, val effectiveAtEpochMillis: Long,
    val affectedQuantity: BigDecimal, val splitRatio: BigDecimal? = null,
    /** Base-currency dividend receivable recognized at ex-date, not necessarily cash paid yet. */
    val dividendReceivableBase: BigDecimal = BigDecimal.ZERO,
    val payableAtEpochMillis: Long? = null,
    val settlementPrice: BigDecimal? = null,
    val settlementProceedsBase: BigDecimal = BigDecimal.ZERO
)
data class BacktestRunResult(
    val runId: String,
    val datasetFingerprint: String,
    val fills: List<BacktestFill>,
    /** Intents with no fill at all (no bar, delisted, outside the universe, no liquidity). */
    val unfilledIntentIds: List<String>,
    val endingCash: BigDecimal,
    val totalCostsBase: BigDecimal,
    val openPositions: List<BacktestPosition>,
    /** Realized P&L after sale commissions and historical cost basis release. */
    val realizedPnlBase: BigDecimal,
    val positionValuations: List<BacktestPositionValuation> = emptyList(),
    val unrealizedPnlBase: BigDecimal = BigDecimal.ZERO,
    val endingEquityBase: BigDecimal = endingCash,
    val totalPnlBase: BigDecimal = realizedPnlBase,
    val corporateActionEffects: List<BacktestCorporateActionEffect> = emptyList(),
    /** Accrued dividend receivables not yet paid into cash at the backtest end. */
    val dividendReceivablesBase: BigDecimal = BigDecimal.ZERO,
    val universeBasis: BacktestUniverseBasis = BacktestUniverseBasis.STATIC_UNVERIFIED,
    val survivorshipBiasRisk: Boolean = true,
    val equityCurve: List<BacktestEquityPoint> = emptyList(),
    /** Filled below the requested quantity (the fill is in [fills]); never also in [unfilledIntentIds]. */
    val partialIntentIds: List<String> = emptyList(),
    val rejectedIntents: List<BacktestRejectedIntent> = emptyList(),
    /** Curve timestamps skipped because no fresh price/FX valuation existed (the curve has no point there). */
    val equityCurveGapAtEpochMillis: List<Long> = emptyList()
)

/**
 * Deterministic execution replay over an immutable, versioned dataset.
 *
 * Signals execute at the first subsequent listing open, never at the bar that
 * generated the signal. The open must have been available at that instant.
 * FX is selected point-in-time and missing conversion data fails closed.
 */
object BacktestExecutionEngine {
    private val mc = MathContext.DECIMAL128

    private data class SelectedFx(val observedAtEpochMillis: Long, val unitsOfBasePerUnit: BigDecimal)

    /** Latest point-in-time rate linking [currency] with the base currency, as units of base per unit of it. */
    private fun selectFx(request: BacktestRunRequest, currency: String, atEpochMillis: Long): SelectedFx? =
        request.fxRates.asSequence()
            .filter {
                it.links(request.baseCurrency, currency) &&
                    it.observedAtEpochMillis <= atEpochMillis && it.availableAtEpochMillis <= atEpochMillis
            }
            .maxByOrNull(BacktestFxRate::observedAtEpochMillis)
            ?.let {
                val unitsOfBase = requireNotNull(it.unitsOfPerUnit(currency, request.baseCurrency, mc))
                SelectedFx(it.observedAtEpochMillis, unitsOfBase)
            }
    private val basisPoint = BigDecimal("10000")

    fun run(dataset: BacktestDataset, request: BacktestRunRequest): BacktestRunResult {
        require(dataset.bars.isNotEmpty()) { "Backtest dataset cannot be empty" }
        require(request.intents.map { it.intentId }.distinct().size == request.intents.size) {
            "Backtest intent IDs must be unique"
        }
        require(request.intents.all {
            it.intentId.isNotBlank() && it.signalId.isNotBlank() &&
                it.instrumentId.isNotBlank() && it.listingId.isNotBlank() &&
                it.quantity.signum() > 0 &&
                it.generatedAtEpochMillis in request.startAtEpochMillis until request.endAtEpochMillis
        }) { "Backtest intents must be complete and inside the requested period" }

        val barKeys = dataset.bars.map { Triple(it.listingId, it.openAtEpochMillis, it.instrumentId) }
        require(barKeys.distinct().size == barKeys.size) { "Duplicate listing open in backtest dataset" }
        dataset.bars.forEach { bar ->
            require(bar.instrumentId.isNotBlank() && bar.listingId.isNotBlank()) { "Price bar identity is required" }
            require(bar.currency.matches(Regex("[A-Z]{3}"))) { "Invalid price bar currency" }
            require(bar.openAtEpochMillis >= 0L && bar.availableAtEpochMillis >= bar.openAtEpochMillis) {
                "Price bar must not become available before its market timestamp"
            }
            require(bar.openPrice.signum() > 0 && bar.availableQuantity.signum() >= 0) {
                "Price and available quantity are invalid"
            }
        }
        dataset.bars.forEach { bar ->
            require(bar.availableAtEpochMillis <= bar.openAtEpochMillis) {
                "Execution open was not available at the claimed fill time"
            }
        }
        request.fxRates.forEach { fx ->
            require(fx.baseCurrency.matches(Regex("[A-Z]{3}")) &&
                fx.quoteCurrency.matches(Regex("[A-Z]{3}")) && fx.baseCurrency != fx.quoteCurrency) {
                "FX currency pair is invalid"
            }
            require(fx.rate.signum() > 0 && fx.observedAtEpochMillis >= 0L &&
                fx.availableAtEpochMillis >= fx.observedAtEpochMillis) { "FX observation is invalid" }
        }
        require(dataset.corporateActions.map(BacktestCorporateAction::actionId).distinct().size ==
            dataset.corporateActions.size) { "Corporate action IDs must be unique" }
        dataset.corporateActions.forEach { action ->
            require(action.availableAtEpochMillis <= action.effectiveAtEpochMillis) {
                "Corporate action must be available no later than its effective timestamp"
            }
            require(dataset.bars.any {
                it.instrumentId == action.instrumentId && it.listingId == action.listingId &&
                    it.currency == action.currency
            }) { "Corporate action does not match a dataset listing and currency" }
        }
        require(dataset.universeMembership.map(BacktestUniverseMembership::membershipId).distinct().size ==
            dataset.universeMembership.size) { "Universe membership IDs must be unique" }
        require(dataset.universeMembership.isEmpty() ||
            dataset.manifest.universeBasis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP) {
            "Membership history requires the point-in-time universe basis"
        }
        dataset.universeMembership.forEach { membership ->
            require(dataset.bars.any {
                it.instrumentId == membership.instrumentId && it.listingId == membership.listingId
            }) { "Universe membership does not match a dataset listing" }
        }
        dataset.universeMembership.groupBy { it.instrumentId to it.listingId }.values.forEach { intervals ->
            val ordered = intervals.sortedBy(BacktestUniverseMembership::validFromEpochMillis)
            ordered.zipWithNext().forEach { (first, second) ->
                require(first.validUntilEpochMillis != null &&
                    first.validUntilEpochMillis <= second.validFromEpochMillis) {
                    "Universe membership intervals overlap"
                }
            }
        }
        val pointInTimeUniverse = dataset.manifest.universeBasis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP
        if (request.requirePointInTimeUniverse) {
            require(pointInTimeUniverse) { "A point-in-time universe is required for this backtest" }
        }
        if (pointInTimeUniverse) {
            dataset.corporateActions.filterIsInstance<BacktestDelistingSettlement>().forEach { delisting ->
                require(dataset.universeMembership.any {
                    it.instrumentId == delisting.instrumentId && it.listingId == delisting.listingId &&
                        it.validUntilEpochMillis == delisting.effectiveAtEpochMillis
                }) {
                    "Delisting timestamp must close its point-in-time universe membership interval"
                }
            }
            val coverageStart = requireNotNull(dataset.manifest.universeCoverageStartAtEpochMillis)
            val coverageEnd = requireNotNull(dataset.manifest.universeCoverageEndExclusiveEpochMillis)
            require(coverageStart <= request.startAtEpochMillis &&
                coverageEnd > request.endAtEpochMillis) {
                "Point-in-time universe history does not cover the requested backtest period"
            }
            require(dataset.universeMembership.isNotEmpty()) { "Point-in-time universe membership history is empty" }
            request.intents.forEach { intent ->
                require(dataset.universeMembership.any {
                    it.instrumentId == intent.instrumentId && it.listingId == intent.listingId &&
                        it.isActiveAndKnownAt(intent.generatedAtEpochMillis)
                }) {
                    "Trade intent was generated outside its known point-in-time universe membership"
                }
            }
        }

        var cash = request.initialCash
        var dividendReceivablesBase = BigDecimal.ZERO
        data class PendingDividendPayment(val actionId: String, val payableAtEpochMillis: Long, val amountBase: BigDecimal)
        val pendingDividendPayments = mutableListOf<PendingDividendPayment>()
        var totalCosts = BigDecimal.ZERO
        var realizedPnl = BigDecimal.ZERO
        val positions = linkedMapOf<Pair<String, String>, BacktestPosition>()
        val fills = mutableListOf<BacktestFill>()

        data class ScheduledIntent(val intent: BacktestTradeIntent, val bar: BacktestPriceBar)
        val unfilled = mutableListOf<String>()
        val partial = mutableListOf<String>()
        val rejected = mutableListOf<BacktestRejectedIntent>()
        val curveGaps = mutableListOf<Long>()
        val scheduled = request.intents.mapNotNull { intent ->
            val bar = dataset.bars.asSequence()
                .filter {
                    it.instrumentId == intent.instrumentId && it.listingId == intent.listingId &&
                        it.openAtEpochMillis > intent.generatedAtEpochMillis &&
                        it.openAtEpochMillis <= request.endAtEpochMillis &&
                        it.openAtEpochMillis >= request.startAtEpochMillis
                }
                .minByOrNull(BacktestPriceBar::openAtEpochMillis)
            if (bar == null) { unfilled += intent.intentId; null } else ScheduledIntent(intent, bar)
        }.sortedWith(compareBy<ScheduledIntent> { it.bar.openAtEpochMillis }
            .thenBy { it.intent.generatedAtEpochMillis }.thenBy { it.intent.intentId })

        val actions = dataset.corporateActions
            .filter { it.effectiveAtEpochMillis in request.startAtEpochMillis..request.endAtEpochMillis }
            .sortedWith(compareBy<BacktestCorporateAction> { it.effectiveAtEpochMillis }
                .thenBy {
                    when (it) {
                        is BacktestStockSplit -> 0
                        is BacktestCashDividend -> 1
                        is BacktestDelistingSettlement -> 2
                    }
                }.thenBy { it.actionId })
        val pendingQuantities = request.intents.associate { it.intentId to it.quantity }.toMutableMap()
        val actionEffects = mutableListOf<BacktestCorporateActionEffect>()
        val consumedLiquidity = mutableMapOf<Triple<String, Long, String>, BigDecimal>()
        val delistedListings = mutableSetOf<Pair<String, String>>()
        var actionIndex = 0

        fun corporateActionFx(currency: String, atEpochMillis: Long): BigDecimal {
            if (currency == request.baseCurrency) return BigDecimal.ONE
            val selected = selectFx(request, currency, atEpochMillis)
                ?: throw IllegalArgumentException("No point-in-time corporate-action FX rate for " + currency + "/" + request.baseCurrency)
            require(atEpochMillis - selected.observedAtEpochMillis <= request.maxCorporateActionFxAgeMillis) {
                "Corporate-action FX rate is stale for " + currency + "/" + request.baseCurrency
            }
            return selected.unitsOfBasePerUnit
        }

        fun applyActionsThrough(timestamp: Long) {
            while (actionIndex < actions.size && actions[actionIndex].effectiveAtEpochMillis <= timestamp) {
                val action = actions[actionIndex++]
                val key = action.instrumentId to action.listingId
                val held = positions[key]
                val entitledQuantity = held?.quantity ?: BigDecimal.ZERO
                when (action) {
                    is BacktestStockSplit -> {
                        if (held != null) positions[key] = held.copy(
                            quantity = held.quantity.multiply(action.newSharesPerOldShare, mc)
                        )
                        scheduled.filter {
                            it.intent.instrumentId == action.instrumentId &&
                                it.intent.listingId == action.listingId &&
                                it.intent.generatedAtEpochMillis < action.effectiveAtEpochMillis &&
                                it.bar.openAtEpochMillis >= action.effectiveAtEpochMillis
                        }.forEach { pending ->
                            pendingQuantities[pending.intent.intentId] =
                                requireNotNull(pendingQuantities[pending.intent.intentId])
                                    .multiply(action.newSharesPerOldShare, mc)
                        }
                        actionEffects += BacktestCorporateActionEffect(
                            action.actionId, BacktestCorporateActionType.STOCK_SPLIT,
                            action.instrumentId, action.listingId, action.currency,
                            action.effectiveAtEpochMillis, entitledQuantity,
                            splitRatio = action.newSharesPerOldShare
                        )
                    }
                    is BacktestCashDividend -> {
                        val dividendBase = if (held == null) BigDecimal.ZERO else
                            entitledQuantity.multiply(action.amountPerShare, mc)
                                .multiply(corporateActionFx(action.currency, action.effectiveAtEpochMillis), mc)
                        dividendReceivablesBase = dividendReceivablesBase.add(dividendBase, mc)
                        if (dividendBase.signum() > 0) {
                            pendingDividendPayments += PendingDividendPayment(
                                actionId = action.actionId,
                                payableAtEpochMillis = action.payableAtEpochMillis,
                                amountBase = dividendBase
                            )
                        }
                        actionEffects += BacktestCorporateActionEffect(
                            action.actionId, BacktestCorporateActionType.CASH_DIVIDEND,
                            action.instrumentId, action.listingId, action.currency,
                            action.effectiveAtEpochMillis, entitledQuantity,
                            dividendReceivableBase = dividendBase,
                            payableAtEpochMillis = action.payableAtEpochMillis
                        )
                    }
                    is BacktestDelistingSettlement -> {
                        delistedListings += key
                        val settlementProceeds = if (held == null) BigDecimal.ZERO else
                            entitledQuantity.multiply(action.settlementPrice, mc)
                                .multiply(corporateActionFx(action.currency, action.effectiveAtEpochMillis), mc)
                        if (held != null) {
                            cash = cash.add(settlementProceeds, mc)
                            realizedPnl = realizedPnl.add(settlementProceeds.subtract(held.costBasisBase, mc), mc)
                            positions.remove(key)
                        }
                        actionEffects += BacktestCorporateActionEffect(
                            action.actionId, BacktestCorporateActionType.DELISTING_SETTLEMENT,
                            action.instrumentId, action.listingId, action.currency,
                            action.effectiveAtEpochMillis, entitledQuantity,
                            settlementPrice = action.settlementPrice,
                            settlementProceedsBase = settlementProceeds
                        )
                    }
                }
            }
            val duePayments = pendingDividendPayments
                .filter { it.payableAtEpochMillis <= timestamp }
                .sortedWith(compareBy<PendingDividendPayment> { it.payableAtEpochMillis }.thenBy { it.actionId })
            duePayments.forEach { payment ->
                cash = cash.add(payment.amountBase, mc)
                dividendReceivablesBase = dividendReceivablesBase.subtract(payment.amountBase, mc)
                pendingDividendPayments.remove(payment)
            }
        }

        fun executeScheduledIntent(scheduledIntent: ScheduledIntent) {
            val intent = scheduledIntent.intent
            val bar = scheduledIntent.bar
            applyActionsThrough(bar.openAtEpochMillis)
            val positionKey = intent.instrumentId to intent.listingId
            if (positionKey in delistedListings) {
                unfilled += intent.intentId
                return
            }
            if (pointInTimeUniverse && !dataset.universeMembership.any {
                    it.instrumentId == intent.instrumentId && it.listingId == intent.listingId &&
                        it.isActiveAndKnownAt(bar.openAtEpochMillis)
                }) {
                unfilled += intent.intentId
                return
            }
            val liquidityKey = Triple(bar.listingId, bar.openAtEpochMillis, bar.instrumentId)
            val remainingLiquidity = bar.availableQuantity.subtract(consumedLiquidity[liquidityKey] ?: BigDecimal.ZERO)
            val requestedQuantity = requireNotNull(pendingQuantities[intent.intentId])
            val fillQuantity = requestedQuantity.min(remainingLiquidity)
            if (fillQuantity.signum() <= 0) { unfilled += intent.intentId; return }

            val fx = if (bar.currency == request.baseCurrency) BigDecimal.ONE else
                selectFx(request, bar.currency, bar.openAtEpochMillis)?.unitsOfBasePerUnit
                    ?: throw IllegalArgumentException(
                        "No point-in-time FX rate for " + bar.currency + "/" + request.baseCurrency + " at fill time"
                    )

            val adverseRate = request.costs.spreadBasisPoints.divide(basisPoint.multiply(BigDecimal("2")), mc)
                .add(request.costs.slippageBasisPoints.divide(basisPoint, mc))
            val priceFactor = if (intent.side == BacktestSide.BUY) BigDecimal.ONE.add(adverseRate)
                else BigDecimal.ONE.subtract(adverseRate)
            require(priceFactor.signum() > 0) { "Execution costs make the fill price non-positive" }
            val executionPrice = bar.openPrice.multiply(priceFactor, mc)
            val grossValueBase = executionPrice.multiply(fillQuantity, mc).multiply(fx, mc)
            val commission = request.costs.fixedCommission.add(
                grossValueBase.multiply(request.costs.proportionalCommissionRate, mc), mc
            )
            val executionCost = executionPrice.subtract(bar.openPrice).abs()
                .multiply(fillQuantity, mc).multiply(fx, mc)
            val fillCosts = commission.add(executionCost, mc)
            val existingPosition = positions[positionKey]
            val newCash = if (intent.side == BacktestSide.BUY) {
                cash.subtract(grossValueBase, mc).subtract(commission, mc)
            } else {
                cash.add(grossValueBase, mc).subtract(commission, mc)
            }
            val rejection = when {
                intent.side == BacktestSide.SELL &&
                    (existingPosition == null || existingPosition.quantity < requestedQuantity) ->
                    BacktestRejectionReason.INSUFFICIENT_POSITION
                newCash.signum() < 0 -> BacktestRejectionReason.INSUFFICIENT_CASH
                else -> null
            }
            if (rejection != null) {
                rejected += BacktestRejectedIntent(intent.intentId, rejection)
                return
            }
            if (fillQuantity < requestedQuantity) partial += intent.intentId
            consumedLiquidity[liquidityKey] = (consumedLiquidity[liquidityKey] ?: BigDecimal.ZERO).add(fillQuantity)
            cash = newCash

            if (intent.side == BacktestSide.BUY) {
                val acquisitionCost = grossValueBase.add(commission, mc)
                positions[positionKey] = if (existingPosition == null)
                    BacktestPosition(intent.instrumentId, intent.listingId, fillQuantity, acquisitionCost, bar.currency)
                else existingPosition.copy(
                    quantity = existingPosition.quantity.add(fillQuantity, mc),
                    costBasisBase = existingPosition.costBasisBase.add(acquisitionCost, mc)
                )
            } else {
                val held = requireNotNull(existingPosition)
                val releasedCostBasis = held.costBasisBase.multiply(fillQuantity, mc).divide(held.quantity, mc)
                realizedPnl = realizedPnl.add(
                    grossValueBase.subtract(commission, mc).subtract(releasedCostBasis, mc), mc
                )
                val remainingQuantity = held.quantity.subtract(fillQuantity, mc)
                if (remainingQuantity.signum() == 0) positions.remove(positionKey)
                else positions[positionKey] = held.copy(
                    quantity = remainingQuantity,
                    costBasisBase = held.costBasisBase.subtract(releasedCostBasis, mc)
                )
            }
            totalCosts = totalCosts.add(fillCosts, mc)
            fills += BacktestFill(
                intentId = intent.intentId, signalId = intent.signalId,
                instrumentId = intent.instrumentId, listingId = intent.listingId,
                side = intent.side, filledAtEpochMillis = bar.openAtEpochMillis,
                quantity = fillQuantity, executionPrice = executionPrice, fxRate = fx,
                grossValueBase = grossValueBase, commissionBase = commission,
                executionCostBase = executionCost, totalCostsBase = fillCosts
            )
        }

        fun valuationsAt(timestamp: Long): List<BacktestPositionValuation>? {
            val result = mutableListOf<BacktestPositionValuation>()
            positions.values.sortedWith(
                compareBy<BacktestPosition> { it.instrumentId }.thenBy { it.listingId }
            ).forEach { position ->
                val lastPrice = dataset.bars.asSequence()
                    .filter {
                        it.instrumentId == position.instrumentId && it.listingId == position.listingId &&
                            it.currency == position.currency && it.openAtEpochMillis <= timestamp &&
                            it.availableAtEpochMillis <= timestamp
                    }
                    .maxByOrNull(BacktestPriceBar::openAtEpochMillis) ?: return null
                if (timestamp - lastPrice.openAtEpochMillis > request.maxValuationPriceAgeMillis) return null
                val latestActionAt = dataset.corporateActions.asSequence()
                    .filter {
                        it.instrumentId == position.instrumentId && it.listingId == position.listingId &&
                            it.effectiveAtEpochMillis <= timestamp
                    }
                    .maxOfOrNull(BacktestCorporateAction::effectiveAtEpochMillis)
                if (latestActionAt != null && lastPrice.openAtEpochMillis < latestActionAt) return null
                val fx = if (position.currency == request.baseCurrency) {
                    BigDecimal.ONE
                } else {
                    val selected = selectFx(request, position.currency, timestamp) ?: return null
                    if (timestamp - selected.observedAtEpochMillis > request.maxValuationFxAgeMillis) return null
                    selected.unitsOfBasePerUnit
                }
                result += BacktestPositionValuation(
                    instrumentId = position.instrumentId,
                    listingId = position.listingId,
                    currency = position.currency,
                    quantity = position.quantity,
                    price = lastPrice.openPrice,
                    priceAtEpochMillis = lastPrice.openAtEpochMillis,
                    fxRate = fx,
                    marketValueBase = position.quantity.multiply(lastPrice.openPrice, mc).multiply(fx, mc)
                )
            }
            return result
        }

        fun equityPointAt(timestamp: Long): BacktestEquityPoint? {
            val valuations = valuationsAt(timestamp) ?: return null
            val marketValue = valuations.fold(BigDecimal.ZERO) { total, valuation ->
                total.add(valuation.marketValueBase, mc)
            }
            val costBasis = positions.values.fold(BigDecimal.ZERO) { total, position ->
                total.add(position.costBasisBase, mc)
            }
            val unrealized = marketValue.subtract(costBasis, mc)
            val equity = cash.add(marketValue).add(dividendReceivablesBase)
            return BacktestEquityPoint(
                timestampEpochMillis = timestamp,
                cashBase = cash,
                marketValueBase = marketValue,
                dividendReceivablesBase = dividendReceivablesBase,
                equityBase = equity,
                realizedPnlBase = realizedPnl,
                unrealizedPnlBase = unrealized
            )
        }

        val scheduledByTime = scheduled.groupBy { it.bar.openAtEpochMillis }
        val barTimes = dataset.bars.asSequence()
            .filter { it.openAtEpochMillis in request.startAtEpochMillis..request.endAtEpochMillis }
            .map(BacktestPriceBar::openAtEpochMillis).toSet()
        val actionTimes = actions.map(BacktestCorporateAction::effectiveAtEpochMillis)
        val paymentTimes = dataset.corporateActions.filterIsInstance<BacktestCashDividend>()
            .map(BacktestCashDividend::payableAtEpochMillis)
        val timeline = (
            setOf(request.startAtEpochMillis, request.endAtEpochMillis) +
                barTimes + scheduledByTime.keys + actionTimes + paymentTimes
            ).filter { it in request.startAtEpochMillis..request.endAtEpochMillis }.distinct().sorted()
        val equityCurve = mutableListOf<BacktestEquityPoint>()
        timeline.forEach { timestamp ->
            applyActionsThrough(timestamp)
            scheduledByTime[timestamp].orEmpty().forEach(::executeScheduledIntent)
            if (timestamp == request.startAtEpochMillis || timestamp == request.endAtEpochMillis ||
                timestamp in barTimes) {
                val point = equityPointAt(timestamp)
                if (point == null) curveGaps += timestamp else equityCurve += point
            }
        }

        applyActionsThrough(request.endAtEpochMillis)

        val valuations = positions.values.sortedWith(
            compareBy<BacktestPosition> { it.instrumentId }.thenBy { it.listingId }
        ).map { position ->
            val lastPrice = dataset.bars.asSequence()
                .filter {
                    it.instrumentId == position.instrumentId && it.listingId == position.listingId &&
                        it.currency == position.currency && it.openAtEpochMillis <= request.endAtEpochMillis &&
                        it.availableAtEpochMillis <= request.endAtEpochMillis
                }
                .maxByOrNull(BacktestPriceBar::openAtEpochMillis)
                ?: throw IllegalArgumentException(
                    "No point-in-time closing valuation price for ${position.instrumentId}/${position.listingId}"
                )
            require(request.endAtEpochMillis - lastPrice.openAtEpochMillis <= request.maxValuationPriceAgeMillis) {
                "Closing valuation price is stale for ${position.instrumentId}/${position.listingId}"
            }
            val latestCorporateActionAt = dataset.corporateActions.asSequence()
                .filter {
                    it.instrumentId == position.instrumentId && it.listingId == position.listingId &&
                        it.effectiveAtEpochMillis <= request.endAtEpochMillis
                }
                .maxOfOrNull(BacktestCorporateAction::effectiveAtEpochMillis)
            require(latestCorporateActionAt == null || lastPrice.openAtEpochMillis >= latestCorporateActionAt) {
                "Closing valuation price predates the latest corporate action for ${position.instrumentId}/${position.listingId}"
            }
            val valuationFx = if (position.currency == request.baseCurrency) {
                BigDecimal.ONE
            } else {
                selectFx(request, position.currency, request.endAtEpochMillis)
                    ?.also { fx ->
                        require(request.endAtEpochMillis - fx.observedAtEpochMillis <= request.maxValuationFxAgeMillis) {
                            "Closing valuation FX rate is stale for ${position.currency}/${request.baseCurrency}"
                        }
                    }?.unitsOfBasePerUnit
                    ?: throw IllegalArgumentException(
                        "No point-in-time closing FX rate for ${position.currency}/${request.baseCurrency}"
                    )
            }
            BacktestPositionValuation(
                instrumentId = position.instrumentId,
                listingId = position.listingId,
                currency = position.currency,
                quantity = position.quantity,
                price = lastPrice.openPrice,
                priceAtEpochMillis = lastPrice.openAtEpochMillis,
                fxRate = valuationFx,
                marketValueBase = position.quantity.multiply(lastPrice.openPrice, mc).multiply(valuationFx, mc)
            )
        }
        val marketValue = valuations.fold(BigDecimal.ZERO) { total, valuation ->
            total.add(valuation.marketValueBase, mc)
        }
        val unrealizedPnl = marketValue.subtract(
            positions.values.fold(BigDecimal.ZERO) { total, position -> total.add(position.costBasisBase, mc) }, mc
        )
        val endingEquity = cash.add(marketValue).add(dividendReceivablesBase)
        val totalPnl = endingEquity.subtract(request.initialCash, mc)

        return BacktestRunResult(
            runId = request.runId,
            datasetFingerprint = dataset.manifest.contentFingerprint,
            fills = fills,
            unfilledIntentIds = unfilled,
            endingCash = cash,
            totalCostsBase = totalCosts,
            openPositions = positions.values.sortedWith(
                compareBy<BacktestPosition> { it.instrumentId }.thenBy { it.listingId }
            ),
            realizedPnlBase = realizedPnl,
            positionValuations = valuations,
            unrealizedPnlBase = unrealizedPnl,
            endingEquityBase = endingEquity,
            totalPnlBase = totalPnl,
            corporateActionEffects = actionEffects,
            dividendReceivablesBase = dividendReceivablesBase,
            universeBasis = dataset.manifest.universeBasis,
            survivorshipBiasRisk = !pointInTimeUniverse,
            equityCurve = equityCurve,
            partialIntentIds = partial,
            rejectedIntents = rejected,
            equityCurveGapAtEpochMillis = curveGaps
        )
    }
}
