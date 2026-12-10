package com.aportiq.core.data

import com.aportiq.core.domain.BacktestRunRequest
import com.aportiq.core.domain.BacktestRunResult
import java.math.BigDecimal

/**
 * Stable, versioned serialization for experiment evidence.
 * It deliberately avoids data-class toString(), whose format is not a storage contract.
 */
object BacktestExperimentPayloadCodec {
    fun encodeRequest(request: BacktestRunRequest): String = buildString {
        append("aportiq-backtest-request-v4\n")
        append(record("header", listOf(
            request.runId, request.baseCurrency, request.startAtEpochMillis.toString(),
            request.endAtEpochMillis.toString(), decimal(request.initialCash),
            request.maxValuationPriceAgeMillis.toString(), request.maxValuationFxAgeMillis.toString(),
            request.maxCorporateActionFxAgeMillis.toString(), request.requirePointInTimeUniverse.toString()
        )))
        request.intents.sortedWith(compareBy({ it.generatedAtEpochMillis }, { it.intentId })).forEach { intent ->
            append(record("intent", listOf(
                intent.intentId, intent.signalId, intent.instrumentId, intent.listingId,
                intent.side.name, decimal(intent.quantity), intent.generatedAtEpochMillis.toString()
            )))
        }
        request.fxRates.sortedWith(compareBy(
            { it.baseCurrency }, { it.quoteCurrency }, { it.observedAtEpochMillis },
            { it.availableAtEpochMillis }, { decimal(it.rate) }
        )).forEach { fx ->
            append(record("fx", listOf(
                fx.baseCurrency, fx.quoteCurrency, decimal(fx.rate),
                fx.observedAtEpochMillis.toString(), fx.availableAtEpochMillis.toString()
            )))
        }
        append(record("costs", listOf(
            decimal(request.costs.fixedCommission),
            decimal(request.costs.proportionalCommissionRate),
            decimal(request.costs.spreadBasisPoints),
            decimal(request.costs.slippageBasisPoints)
        )))
    }

    fun encodeResult(result: BacktestRunResult): String = buildString {
        append("aportiq-backtest-result-v8\n")
        append(record("header", listOf(
            result.runId, result.datasetFingerprint, decimal(result.endingCash),
            decimal(result.totalCostsBase), decimal(result.realizedPnlBase),
            decimal(result.unrealizedPnlBase), decimal(result.endingEquityBase), decimal(result.totalPnlBase),
            decimal(result.dividendReceivablesBase), result.universeBasis.name, result.survivorshipBiasRisk.toString()
        )))
        result.fills.sortedWith(compareBy({ it.filledAtEpochMillis }, { it.intentId })).forEach { fill ->
            append(record("fill", listOf(
                fill.intentId, fill.signalId, fill.instrumentId, fill.listingId, fill.side.name,
                fill.filledAtEpochMillis.toString(), decimal(fill.quantity), decimal(fill.executionPrice),
                decimal(fill.fxRate), decimal(fill.grossValueBase), decimal(fill.commissionBase),
                decimal(fill.executionCostBase), decimal(fill.totalCostsBase)
            )))
        }
        result.openPositions.sortedWith(compareBy({ it.instrumentId }, { it.listingId })).forEach { position ->
            append(record("position", listOf(
                position.instrumentId, position.listingId, decimal(position.quantity),
                decimal(position.costBasisBase), position.currency
            )))
        }
        result.positionValuations.sortedWith(compareBy({ it.instrumentId }, { it.listingId })).forEach { valuation ->
            append(record("valuation", listOf(valuation.instrumentId, valuation.listingId, valuation.currency,
                decimal(valuation.quantity), decimal(valuation.price), valuation.priceAtEpochMillis.toString(),
                decimal(valuation.fxRate), decimal(valuation.marketValueBase))))
        }
        result.equityCurve.sortedBy { it.timestampEpochMillis }.forEach { point ->
            append(record("equity", listOf(
                point.timestampEpochMillis.toString(), decimal(point.cashBase),
                decimal(point.marketValueBase), decimal(point.dividendReceivablesBase),
                decimal(point.equityBase), decimal(point.realizedPnlBase), decimal(point.unrealizedPnlBase),
                point.sourceTimestampEpochMillis.toString(), point.carriedForward.toString()
            )))
        }
        result.unfilledIntentIds.sorted().forEach { append(record("unfilled", listOf(it))) }
        result.partialIntentIds.sorted().forEach { append(record("partial", listOf(it))) }
        result.rejectedIntents.sortedBy { it.intentId }.forEach {
            append(record("rejected", listOf(it.intentId, it.reason.name)))
        }
        result.equityCurveGapAtEpochMillis.sorted().forEach { append(record("curve-gap", listOf(it.toString()))) }
        result.corporateActionEffects.sortedWith(compareBy({ it.effectiveAtEpochMillis }, { it.actionId }))
            .forEach { effect ->
                append(record("corporate-action", listOf(
                    effect.actionId, effect.actionType.name, effect.instrumentId, effect.listingId,
                    effect.currency, effect.effectiveAtEpochMillis.toString(), decimal(effect.affectedQuantity),
                    effect.splitRatio?.let(::decimal).orEmpty(), decimal(effect.dividendReceivableBase),
                    effect.payableAtEpochMillis?.toString().orEmpty(),
                    effect.settlementPrice?.let(::decimal).orEmpty(),
                    decimal(effect.settlementProceedsBase)
                )))
            }
    }

    private fun record(tag: String, fields: List<String>): String = buildString {
        append(field(tag))
        fields.forEach { append(field(it)) }
        append('\n')
    }

    private fun field(value: String): String = "${value.toByteArray(Charsets.UTF_8).size}:$value"

    private fun decimal(value: BigDecimal): String =
        value.stripTrailingZeros().toPlainString().let { if (it == "-0") "0" else it }
}
