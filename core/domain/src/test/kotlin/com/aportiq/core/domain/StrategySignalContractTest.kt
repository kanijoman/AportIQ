package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class StrategySignalContractTest {
    private fun validSignal() = StrategySignal(
        schemaVersion = StrategySignal.CURRENT_SCHEMA_VERSION,
        signalId = "signal-1",
        evaluationId = "evaluation-1",
        portfolioId = "portfolio-1",
        instrumentId = "instrument-1",
        action = SignalAction.BUY,
        strategyId = "mean-reversion-experiment",
        strategyVersion = "1.2.0",
        generatedAtEpochMillis = 2_000,
        validUntilEpochMillis = 3_000,
        horizon = SignalHorizon.END_OF_DAY,
        referencePrice = BigDecimal("100.25"),
        currency = "EUR",
        priceObservedAtEpochMillis = 1_900,
        rationale = "Momentum and volatility conditions support a test entry.",
        assumptions = listOf("Daily close is final for the evaluated session."),
        evidence = listOf(
            SignalEvidence(
                feature = "momentum_20d",
                value = BigDecimal("0.12"),
                unit = "ratio",
                source = "market-data:test",
                observedAtEpochMillis = 1_900,
                explanation = "Positive 20-day momentum."
            )
        ),
        invalidationConditions = listOf(
            SignalInvalidation(
                condition = "close_below_support",
                description = "Invalidate if the daily close breaks the support level.",
                threshold = BigDecimal("95.00"),
                unit = "EUR"
            )
        ),
        confidence = BigDecimal("0.65")
    )

    @Test
    fun acceptsACompleteVersionedSignalWithoutEmbeddingRiskOrExecution() {
        val signal = validSignal()

        StrategySignalValidator.validate(signal)

        assertEquals(StrategySignal.CURRENT_SCHEMA_VERSION, signal.schemaVersion)
        assertEquals(SignalAction.BUY, signal.action)
    }

    @Test
    fun rejectsUnsupportedSchemaVersions() {
        assertRejected(validSignal().copy(schemaVersion = 99))
    }

    @Test
    fun rejectsSignalsThatExpireBeforeTheyAreGenerated() {
        assertRejected(validSignal().copy(validUntilEpochMillis = 2_000))
        assertRejected(validSignal().copy(validUntilEpochMillis = 1_999))
    }

    @Test
    fun rejectsMissingIdentityOrStrategyVersion() {
        assertRejected(validSignal().copy(signalId = " "))
        assertRejected(validSignal().copy(evaluationId = ""))
        assertRejected(validSignal().copy(portfolioId = ""))
        assertRejected(validSignal().copy(instrumentId = " "))
        assertRejected(validSignal().copy(strategyId = ""))
        assertRejected(validSignal().copy(strategyVersion = " "))
    }

    @Test
    fun rejectsNonPositiveReferencePriceOrInvalidCurrency() {
        assertRejected(validSignal().copy(referencePrice = BigDecimal.ZERO))
        assertRejected(validSignal().copy(referencePrice = BigDecimal("-1")))
        assertRejected(validSignal().copy(currency = "EURO"))
        assertRejected(validSignal().copy(currency = "eur"))
    }

    @Test
    fun rejectsPriceAndEvidenceObservedAfterSignalGeneration() {
        assertRejected(validSignal().copy(priceObservedAtEpochMillis = 2_001))
        val futureEvidence = validSignal().evidence.map {
            it.copy(observedAtEpochMillis = 2_001)
        }
        assertRejected(validSignal().copy(evidence = futureEvidence))
    }

    @Test
    fun requiresAssumptionsEvidenceAndInvalidationConditions() {
        assertRejected(validSignal().copy(assumptions = emptyList()))
        assertRejected(validSignal().copy(assumptions = listOf(" ")))
        assertRejected(validSignal().copy(evidence = emptyList()))
        assertRejected(validSignal().copy(invalidationConditions = emptyList()))
    }

    @Test
    fun rejectsMalformedEvidenceAndInvalidationEntries() {
        assertRejected(validSignal().copy(evidence = listOf(
            validSignal().evidence.single().copy(feature = " ", source = "")
        )))
        assertRejected(validSignal().copy(invalidationConditions = listOf(
            validSignal().invalidationConditions.single().copy(condition = "", description = " ")
        )))
    }

    @Test
    fun confidenceIsOptionalButMustBeWithinZeroAndOneWhenPresent() {
        StrategySignalValidator.validate(validSignal().copy(confidence = null))
        assertRejected(validSignal().copy(confidence = BigDecimal("-0.01")))
        assertRejected(validSignal().copy(confidence = BigDecimal("1.01")))
    }

    private fun assertRejected(signal: StrategySignal) {
        try {
            StrategySignalValidator.validate(signal)
            fail("Expected invalid strategy signal to be rejected")
        } catch (_: StrategySignalContractException) {
            // Expected contract rejection.
        }
    }
}
