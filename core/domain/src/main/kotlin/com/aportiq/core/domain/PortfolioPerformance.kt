package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.RoundingMode

enum class MarketPriceBasis { RAW, SPLIT_ADJUSTED, TOTAL_RETURN_ADJUSTED, UNKNOWN }

/**
 * A point-in-time market observation. RAW prices are required for portfolio
 * valuation because ledger quantities represent actual units held.
 */
data class MarketPriceObservation(
    val instrumentId: String,
    val currency: String,
    val price: BigDecimal,
    val observedAtEpochMillis: Long,
    val source: String,
    val basis: MarketPriceBasis = MarketPriceBasis.RAW
)

/**
 * FX rate convention: one unit of baseCurrency equals [rate] units of
 * quoteCurrency. The observation is never assumed to be valid before its
 * timestamp or beyond the caller's maximum age.
 */
data class FxObservation(
    val baseCurrency: String,
    val quoteCurrency: String,
    val rate: BigDecimal,
    val observedAtEpochMillis: Long,
    val source: String
)

data class PortfolioPerformanceSnapshot(
    val baseCurrency: String,
    val valuationAtEpochMillis: Long,
    val cashValueBase: BigDecimal,
    val marketValueBase: BigDecimal,
    val totalEquityBase: BigDecimal,
    val openCostBasisBase: BigDecimal,
    val realizedPnlBase: BigDecimal,
    val unrealizedPnlBase: BigDecimal,
    /** Informational only: already reflected in cost basis and sale proceeds. Do not subtract again. */
    val feesBase: BigDecimal,
    /** Signed external deposits (+) and withdrawals (-); never classified as investment P&L. */
    val externalFlowsBase: BigDecimal,
    val marketDataUsed: List<MarketPriceObservation>,
    val fxDataUsed: List<FxObservation>
) {
    val investmentPnlBase: BigDecimal get() = realizedPnlBase.add(unrealizedPnlBase)
}

/**
 * Point-in-time valuation and P&L calculation over the append-only ledger.
 *
 * FX observations are used directly or inversely; no synthetic triangulation
 * is performed. Realized P&L, fees and external flows use FX available at the
 * event timestamp. Cash, open cost basis and market value use FX available at
 * the valuation timestamp. TWR/MWR and benchmark-relative returns are separate
 * reporting concerns.
 */
object PortfolioPerformanceCalculator {
    private val roundingMode = RoundingMode.HALF_EVEN
    private const val FX_SCALE = 16

    private data class FxConversion(
        val value: BigDecimal,
        val observation: FxObservation?
    )

    private data class PnlComponent(
        val amount: BigDecimal,
        val currency: String,
        val timestamp: Long
    )

    fun calculate(
        events: List<LedgerEvent>,
        marketPrices: List<MarketPriceObservation>,
        fxObservations: List<FxObservation>,
        baseCurrency: String,
        valuationAtEpochMillis: Long,
        maxDataAgeMillis: Long
    ): PortfolioPerformanceSnapshot {
        requireCurrency(baseCurrency)
        require(maxDataAgeMillis >= 0) { "Maximum data age cannot be negative" }

        validateMarketPrices(marketPrices)
        validateFxObservations(fxObservations)

        val asOfEvents = events.filter { it.occurredAtEpochMillis <= valuationAtEpochMillis }
        val projection = LedgerProjector.projectDetailed(asOfEvents)
        val reversedIds = asOfEvents.filter { it.reversesEventId != null }
            .flatMap { listOf(it.id, requireNotNull(it.reversesEventId)) }
            .toSet()
        val effectiveEvents = asOfEvents.filterNot { it.id.isNotBlank() && it.id in reversedIds }
            .sortedBy { it.occurredAtEpochMillis }

        val openCostByAccountInstrument = mutableMapOf<Triple<AccountAttribution, String?, String>, BigDecimal>()
        val quantityByAccountInstrument = mutableMapOf<Triple<AccountAttribution, String?, String>, BigDecimal>()
        val realizedComponents = mutableListOf<PnlComponent>()
        val feeComponents = mutableListOf<PnlComponent>()
        val externalFlowComponents = mutableListOf<PnlComponent>()

        effectiveEvents.forEach { event ->
            when (event.type) {
                LedgerType.BUY -> {
                    val id = requireNotNull(event.instrumentId)
                    val key = Triple(event.accountAttribution, event.brokerAccountId, id)
                    val oldCost = openCostByAccountInstrument[key] ?: BigDecimal.ZERO
                    val oldQuantity = quantityByAccountInstrument[key] ?: BigDecimal.ZERO
                    openCostByAccountInstrument[key] = oldCost
                        .add(event.quantity.multiply(event.unitPrice))
                        .add(event.fee)
                    quantityByAccountInstrument[key] = oldQuantity.add(event.quantity)
                    if (event.fee.signum() > 0) {
                        feeComponents += PnlComponent(event.fee, event.currency, event.occurredAtEpochMillis)
                    }
                }
                LedgerType.SELL -> {
                    val id = requireNotNull(event.instrumentId)
                    val key = Triple(event.accountAttribution, event.brokerAccountId, id)
                    val oldQuantity = quantityByAccountInstrument[key]
                        ?: throw LedgerException("Cannot calculate realized P&L for an unowned instrument in this account")
                    val oldCost = openCostByAccountInstrument.getValue(key)
                    val remaining = oldQuantity.subtract(event.quantity)
                    val removedCost = if (remaining.signum() == 0) oldCost else
                        oldCost.multiply(event.quantity).divide(oldQuantity, LedgerProjector.AVERAGE_COST_SCALE, roundingMode)
                    realizedComponents += PnlComponent(
                        event.cashAmount.subtract(removedCost),
                        event.currency,
                        event.occurredAtEpochMillis
                    )
                    quantityByAccountInstrument[key] = remaining
                    openCostByAccountInstrument[key] = if (remaining.signum() == 0) BigDecimal.ZERO else oldCost.subtract(removedCost)
                    if (event.fee.signum() > 0) {
                        feeComponents += PnlComponent(event.fee, event.currency, event.occurredAtEpochMillis)
                    }
                }
                LedgerType.DEPOSIT, LedgerType.WITHDRAWAL -> {
                    externalFlowComponents += PnlComponent(
                        event.cashAmount,
                        event.currency,
                        event.occurredAtEpochMillis
                    )
                }
                LedgerType.TRANSFER_OUT, LedgerType.TRANSFER_IN -> Unit
            }
        }

        val usedPrices = mutableListOf<MarketPriceObservation>()
        val usedFx = linkedSetOf<FxObservation>()

        fun convert(amount: BigDecimal, currency: String, at: Long): BigDecimal {
            if (amount.signum() == 0 || currency == baseCurrency) return amount
            val conversion = convertCurrency(
                amount, currency, baseCurrency, at, maxDataAgeMillis, fxObservations
            )
            conversion.observation?.let(usedFx::add)
            return conversion.value
        }

        val openCostByInstrument = mutableMapOf<String, BigDecimal>()
        openCostByAccountInstrument.forEach { (key, cost) ->
            openCostByInstrument[key.third] = (openCostByInstrument[key.third] ?: BigDecimal.ZERO).add(cost)
        }

        var cashValueBase = BigDecimal.ZERO
        projection.consolidated.cashByCurrency.forEach { (currency, amount) ->
            cashValueBase = cashValueBase.add(convert(amount, currency, valuationAtEpochMillis))
        }

        var marketValueBase = BigDecimal.ZERO
        var openCostBasisBase = BigDecimal.ZERO
        var unrealizedPnlBase = BigDecimal.ZERO
        projection.consolidated.positions.forEach { (instrumentId, position) ->
            val price = marketPrices.asSequence()
                .filter { it.instrumentId == instrumentId && it.currency == position.currency && it.observedAtEpochMillis <= valuationAtEpochMillis }
                .maxByOrNull { it.observedAtEpochMillis }
                ?: throw LedgerException("Missing market price for $instrumentId at valuation time")
            if (valuationAtEpochMillis - price.observedAtEpochMillis > maxDataAgeMillis) {
                throw LedgerException("Market price for $instrumentId is stale")
            }
            if (price.basis != MarketPriceBasis.RAW) {
                throw LedgerException("RAW market price required for held instrument $instrumentId")
            }
            if (price.currency != position.currency) {
                throw LedgerException("Market price currency mismatch for $instrumentId")
            }
            usedPrices += price
            val marketValue = position.quantity.multiply(price.price)
            val openCost = openCostByInstrument[instrumentId]
                ?: position.quantity.multiply(position.averageCost)
            marketValueBase = marketValueBase.add(convert(marketValue, position.currency, valuationAtEpochMillis))
            openCostBasisBase = openCostBasisBase.add(convert(openCost, position.currency, valuationAtEpochMillis))
            unrealizedPnlBase = unrealizedPnlBase.add(
                convert(marketValue.subtract(openCost), position.currency, valuationAtEpochMillis)
            )
        }

        val realizedPnlBase = realizedComponents.fold(BigDecimal.ZERO) { total, component ->
            total.add(convert(component.amount, component.currency, component.timestamp))
        }
        val feesBase = feeComponents.fold(BigDecimal.ZERO) { total, component ->
            total.add(convert(component.amount, component.currency, component.timestamp))
        }
        val externalFlowsBase = externalFlowComponents.fold(BigDecimal.ZERO) { total, component ->
            total.add(convert(component.amount, component.currency, component.timestamp))
        }

        return PortfolioPerformanceSnapshot(
            baseCurrency = baseCurrency,
            valuationAtEpochMillis = valuationAtEpochMillis,
            cashValueBase = cashValueBase,
            marketValueBase = marketValueBase,
            totalEquityBase = cashValueBase.add(marketValueBase),
            openCostBasisBase = openCostBasisBase,
            realizedPnlBase = realizedPnlBase,
            unrealizedPnlBase = unrealizedPnlBase,
            feesBase = feesBase,
            externalFlowsBase = externalFlowsBase,
            marketDataUsed = usedPrices.distinctBy { it.instrumentId },
            fxDataUsed = usedFx.toList()
        )
    }

    private fun convertCurrency(
        amount: BigDecimal,
        fromCurrency: String,
        toCurrency: String,
        at: Long,
        maxAgeMillis: Long,
        observations: List<FxObservation>
    ): FxConversion {
        val candidate = observations.asSequence()
            .filter { it.observedAtEpochMillis <= at }
            .filter { at - it.observedAtEpochMillis <= maxAgeMillis }
            .mapNotNull { observation ->
                when {
                    observation.baseCurrency == fromCurrency && observation.quoteCurrency == toCurrency ->
                        Triple(observation, false, 1)
                    observation.baseCurrency == toCurrency && observation.quoteCurrency == fromCurrency ->
                        Triple(observation, true, 0)
                    else -> null
                }
            }
            .maxWithOrNull(compareBy<Triple<FxObservation, Boolean, Int>> { it.first.observedAtEpochMillis }.thenBy { it.third })
            ?: throw LedgerException("Missing fresh FX observation for $fromCurrency/$toCurrency at $at")

        val observation = candidate.first
        val converted = if (candidate.second) {
            amount.divide(observation.rate, FX_SCALE, roundingMode)
        } else {
            amount.multiply(observation.rate)
        }
        return FxConversion(converted, observation)
    }

    private fun validateMarketPrices(observations: List<MarketPriceObservation>) {
        observations.forEach {
            require(it.instrumentId.isNotBlank()) { "Market price instrument ID is required" }
            requireCurrency(it.currency)
            require(it.price.signum() > 0) { "Market price must be positive" }
            require(it.source.isNotBlank()) { "Market price source is required" }
        }
        val keys = observations.map { Triple(it.instrumentId, it.currency, it.observedAtEpochMillis) }
        require(keys.size == keys.toSet().size) { "Duplicate market price observation at the same instrument/time" }
    }

    private fun validateFxObservations(observations: List<FxObservation>) {
        observations.forEach {
            requireCurrency(it.baseCurrency)
            requireCurrency(it.quoteCurrency)
            require(it.baseCurrency != it.quoteCurrency) { "FX currencies must differ" }
            require(it.rate.signum() > 0) { "FX rate must be positive" }
            require(it.source.isNotBlank()) { "FX source is required" }
        }
        val keys = observations.map { Triple(it.baseCurrency, it.quoteCurrency, it.observedAtEpochMillis) }
        require(keys.size == keys.toSet().size) { "Duplicate FX observation at the same pair/time" }
    }

    private fun requireCurrency(currency: String) {
        require(currency.matches(Regex("[A-Z]{3}"))) { "Invalid currency: $currency" }
    }
}
