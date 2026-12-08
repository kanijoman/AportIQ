package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext

enum class BacktestPriceBasis { RAW_OPEN }

data class BacktestDatasetManifest(
    val datasetId: String,
    val version: String,
    val providerId: String,
    val universeVersion: String,
    val capturedAtEpochMillis: Long,
    val priceBasis: BacktestPriceBasis,
    /** Stable fingerprint supplied by the immutable dataset publisher. */
    val contentFingerprint: String
) {
    init {
        require(datasetId.isNotBlank() && version.isNotBlank()) { "Dataset identity and version are required" }
        require(providerId.isNotBlank() && universeVersion.isNotBlank()) { "Dataset provenance is required" }
        require(capturedAtEpochMillis >= 0L) { "Dataset capture timestamp is invalid" }
        require(contentFingerprint.isNotBlank()) { "Dataset content fingerprint is required" }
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

data class BacktestDataset(
    val manifest: BacktestDatasetManifest,
    val bars: List<BacktestPriceBar>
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

data class BacktestFxRate(
    val baseCurrency: String,
    val quoteCurrency: String,
    /** Units of base currency for one unit of quote currency. */
    val rate: BigDecimal,
    val observedAtEpochMillis: Long,
    val availableAtEpochMillis: Long
)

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
    val maxValuationFxAgeMillis: Long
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

data class BacktestRunResult(
    val runId: String,
    val datasetFingerprint: String,
    val fills: List<BacktestFill>,
    val unfilledIntentIds: List<String>,
    val endingCash: BigDecimal,
    val totalCostsBase: BigDecimal,
    val openPositions: List<BacktestPosition>,
    /** Realized P&L after sale commissions and historical cost basis release. */
    val realizedPnlBase: BigDecimal,
    val positionValuations: List<BacktestPositionValuation> = emptyList(),
    val unrealizedPnlBase: BigDecimal = BigDecimal.ZERO,
    val endingEquityBase: BigDecimal = endingCash,
    val totalPnlBase: BigDecimal = realizedPnlBase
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

        var cash = request.initialCash
        var totalCosts = BigDecimal.ZERO
        var realizedPnl = BigDecimal.ZERO
        val positions = linkedMapOf<Pair<String, String>, BacktestPosition>()
        val fills = mutableListOf<BacktestFill>()
        val unfilled = mutableListOf<String>()
        val consumedLiquidity = mutableMapOf<Triple<String, Long, String>, BigDecimal>()

        request.intents.sortedWith(compareBy<BacktestTradeIntent> { it.generatedAtEpochMillis }
            .thenBy { it.intentId }).forEach { intent ->
            val bar = dataset.bars.asSequence()
                .filter {
                    it.instrumentId == intent.instrumentId && it.listingId == intent.listingId &&
                        it.openAtEpochMillis > intent.generatedAtEpochMillis &&
                        it.openAtEpochMillis <= request.endAtEpochMillis &&
                        it.openAtEpochMillis >= request.startAtEpochMillis
                }
                .minByOrNull(BacktestPriceBar::openAtEpochMillis)

            if (bar == null) {
                unfilled += intent.intentId
                return@forEach
            }
            val liquidityKey = Triple(bar.listingId, bar.openAtEpochMillis, bar.instrumentId)
            val remainingLiquidity = bar.availableQuantity.subtract(consumedLiquidity[liquidityKey] ?: BigDecimal.ZERO)
            val fillQuantity = intent.quantity.min(remainingLiquidity)
            if (fillQuantity.signum() <= 0) {
                unfilled += intent.intentId
                return@forEach
            }
            if (fillQuantity < intent.quantity) unfilled += intent.intentId
            consumedLiquidity[liquidityKey] = (consumedLiquidity[liquidityKey] ?: BigDecimal.ZERO).add(fillQuantity)

            val fx = if (bar.currency == request.baseCurrency) {
                BigDecimal.ONE
            } else {
                request.fxRates.asSequence()
                    .filter {
                        it.baseCurrency == request.baseCurrency && it.quoteCurrency == bar.currency &&
                            it.observedAtEpochMillis <= bar.openAtEpochMillis &&
                            it.availableAtEpochMillis <= bar.openAtEpochMillis
                    }
                    .maxByOrNull(BacktestFxRate::observedAtEpochMillis)?.rate
                    ?: throw IllegalArgumentException(
                        "No point-in-time FX rate for ${bar.currency}/${request.baseCurrency} at fill time"
                    )
            }

            val adverseRate = request.costs.spreadBasisPoints.divide(basisPoint.multiply(BigDecimal("2")), mc)
                .add(request.costs.slippageBasisPoints.divide(basisPoint, mc))
            val priceFactor = if (intent.side == BacktestSide.BUY) {
                BigDecimal.ONE.add(adverseRate)
            } else {
                BigDecimal.ONE.subtract(adverseRate)
            }
            require(priceFactor.signum() > 0) { "Execution costs make the fill price non-positive" }
            val executionPrice = bar.openPrice.multiply(priceFactor, mc)
            val grossValueBase = executionPrice.multiply(fillQuantity, mc).multiply(fx, mc)
            val commission = request.costs.fixedCommission.add(
                grossValueBase.multiply(request.costs.proportionalCommissionRate, mc), mc
            )
            val executionCost = executionPrice.subtract(bar.openPrice).abs()
                .multiply(fillQuantity, mc).multiply(fx, mc)
            val fillCosts = commission.add(executionCost, mc)

            val positionKey = intent.instrumentId to intent.listingId
            val existingPosition = positions[positionKey]
            if (intent.side == BacktestSide.SELL) {
                require(existingPosition != null && existingPosition.quantity >= intent.quantity) {
                    "Backtest sell order exceeds the position available at execution time"
                }
            }

            cash = if (intent.side == BacktestSide.BUY) {
                cash.subtract(grossValueBase, mc).subtract(commission, mc)
            } else {
                cash.add(grossValueBase, mc).subtract(commission, mc)
            }
            require(cash.signum() >= 0) { "Backtest cash balance cannot become negative" }

            if (intent.side == BacktestSide.BUY) {
                val acquisitionCost = grossValueBase.add(commission, mc)
                positions[positionKey] = if (existingPosition == null) {
                    BacktestPosition(intent.instrumentId, intent.listingId, fillQuantity, acquisitionCost, bar.currency)
                } else {
                    existingPosition.copy(
                        quantity = existingPosition.quantity.add(fillQuantity, mc),
                        costBasisBase = existingPosition.costBasisBase.add(acquisitionCost, mc)
                    )
                }
            } else {
                val held = requireNotNull(existingPosition)
                val releasedCostBasis = held.costBasisBase.multiply(fillQuantity, mc)
                    .divide(held.quantity, mc)
                realizedPnl = realizedPnl.add(
                    grossValueBase.subtract(commission, mc).subtract(releasedCostBasis, mc), mc
                )
                val remainingQuantity = held.quantity.subtract(fillQuantity, mc)
                if (remainingQuantity.signum() == 0) {
                    positions.remove(positionKey)
                } else {
                    positions[positionKey] = held.copy(
                        quantity = remainingQuantity,
                        costBasisBase = held.costBasisBase.subtract(releasedCostBasis, mc)
                    )
                }
            }
            totalCosts = totalCosts.add(fillCosts, mc)
            fills += BacktestFill(
                intentId = intent.intentId,
                signalId = intent.signalId,
                instrumentId = intent.instrumentId,
                listingId = intent.listingId,
                side = intent.side,
                filledAtEpochMillis = bar.openAtEpochMillis,
                quantity = fillQuantity,
                executionPrice = executionPrice,
                fxRate = fx,
                grossValueBase = grossValueBase,
                commissionBase = commission,
                executionCostBase = executionCost,
                totalCostsBase = fillCosts
            )
        }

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
            val valuationFx = if (position.currency == request.baseCurrency) {
                BigDecimal.ONE
            } else {
                request.fxRates.asSequence()
                    .filter {
                        it.baseCurrency == request.baseCurrency && it.quoteCurrency == position.currency &&
                            it.observedAtEpochMillis <= request.endAtEpochMillis &&
                            it.availableAtEpochMillis <= request.endAtEpochMillis
                    }
                    .maxByOrNull(BacktestFxRate::observedAtEpochMillis)
                    ?.also { fx ->
                        require(request.endAtEpochMillis - fx.observedAtEpochMillis <= request.maxValuationFxAgeMillis) {
                            "Closing valuation FX rate is stale for ${position.currency}/${request.baseCurrency}"
                        }
                    }?.rate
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
        val endingEquity = cash.add(marketValue, mc)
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
            totalPnlBase = totalPnl
        )
    }
}
