package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * A strategy's observation about one instrument in one portfolio.
 *
 * This is deliberately not an order: risk limits, sizing, approval, broker
 * routing and execution belong to downstream components.
 */
data class StrategySignal(
    val schemaVersion: Int,
    val signalId: String,
    val portfolioId: String,
    val instrumentId: String,
    val action: SignalAction,
    val strategyId: String,
    val strategyVersion: String,
    val generatedAtEpochMillis: Long,
    val validUntilEpochMillis: Long,
    val horizon: SignalHorizon,
    val referencePrice: BigDecimal,
    val currency: String,
    val priceObservedAtEpochMillis: Long,
    val rationale: String,
    val evidence: List<SignalEvidence>,
    val invalidationConditions: List<SignalInvalidation>,
    val confidence: BigDecimal? = null
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

enum class SignalAction {
    BUY,
    SELL,
    HOLD
}

enum class SignalHorizon {
    INTRADAY,
    END_OF_DAY,
    POSITION
}

/** One auditable input used by the strategy when producing a signal. */
data class SignalEvidence(
    val feature: String,
    val value: BigDecimal,
    val unit: String,
    val source: String,
    val observedAtEpochMillis: Long,
    val explanation: String
)

/** A condition under which the strategy's thesis should no longer be trusted. */
data class SignalInvalidation(
    val condition: String,
    val description: String,
    val threshold: BigDecimal,
    val unit: String
)

class StrategySignalContractException(message: String) : IllegalArgumentException(message)

object StrategySignalValidator {
    private val currencyPattern = Regex("[A-Z]{3}")

    /**
     * Validates structural and temporal integrity only. It does not decide
     * whether a signal is suitable for a portfolio or whether it may be traded.
     */
    fun validate(signal: StrategySignal) {
        if (signal.schemaVersion != StrategySignal.CURRENT_SCHEMA_VERSION) {
            reject("Unsupported strategy signal schema version: ${signal.schemaVersion}")
        }
        requireText(signal.signalId, "signalId")
        requireText(signal.portfolioId, "portfolioId")
        requireText(signal.instrumentId, "instrumentId")
        requireText(signal.strategyId, "strategyId")
        requireText(signal.strategyVersion, "strategyVersion")

        if (signal.generatedAtEpochMillis < 0L || signal.validUntilEpochMillis <= signal.generatedAtEpochMillis) {
            reject("Signal validity must end after a non-negative generation timestamp")
        }
        if (signal.referencePrice.signum() <= 0) reject("Reference price must be positive")
        if (!currencyPattern.matches(signal.currency)) reject("Currency must be an uppercase ISO-style three-letter code")
        if (signal.priceObservedAtEpochMillis < 0L ||
            signal.priceObservedAtEpochMillis > signal.generatedAtEpochMillis
        ) {
            reject("Reference price observation must not postdate signal generation")
        }
        requireText(signal.rationale, "rationale")

        if (signal.evidence.isEmpty()) reject("At least one evidence item is required")
        signal.evidence.forEachIndexed { index, evidence ->
            requireText(evidence.feature, "evidence[$index].feature")
            requireText(evidence.unit, "evidence[$index].unit")
            requireText(evidence.source, "evidence[$index].source")
            requireText(evidence.explanation, "evidence[$index].explanation")
            if (evidence.observedAtEpochMillis < 0L ||
                evidence.observedAtEpochMillis > signal.generatedAtEpochMillis
            ) {
                reject("Evidence[$index] observation must not postdate signal generation")
            }
        }

        if (signal.invalidationConditions.isEmpty()) reject("At least one invalidation condition is required")
        signal.invalidationConditions.forEachIndexed { index, condition ->
            requireText(condition.condition, "invalidationConditions[$index].condition")
            requireText(condition.description, "invalidationConditions[$index].description")
            requireText(condition.unit, "invalidationConditions[$index].unit")
        }

        signal.confidence?.let {
            if (it < BigDecimal.ZERO || it > BigDecimal.ONE) {
                reject("Confidence must be between zero and one")
            }
        }
    }

    private fun requireText(value: String, field: String) {
        if (value.isBlank()) reject("$field must not be blank")
    }

    private fun reject(message: String): Nothing =
        throw StrategySignalContractException(message)
}
