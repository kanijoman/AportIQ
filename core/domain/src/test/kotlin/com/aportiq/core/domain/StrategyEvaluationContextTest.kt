package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class StrategyEvaluationContextTest {
    private fun validContext() = StrategyEvaluationContext(
        schemaVersion = StrategyEvaluationContext.CURRENT_SCHEMA_VERSION,
        evaluationId = "evaluation-1",
        portfolioId = "portfolio-1",
        instrumentId = "instrument-1",
        evaluatedAtEpochMillis = 2_000,
        horizon = SignalHorizon.END_OF_DAY,
        referencePrice = BigDecimal("100.25"),
        currency = "EUR",
        priceObservedAtEpochMillis = 1_900,
        dataAvailableThroughEpochMillis = 1_950,
        inputs = listOf(
            StrategyInput(
                feature = "momentum_20d",
                value = BigDecimal("0.12"),
                unit = "ratio",
                source = "market-data:test",
                observedAtEpochMillis = 1_900
            )
        )
    )

    @Test
    fun acceptsVersionedContextAndPreservesDataAvailabilityBoundary() {
        val context = validContext()

        StrategyEvaluationContextValidator.validate(context)

        assertEquals(StrategyEvaluationContext.CURRENT_SCHEMA_VERSION, context.schemaVersion)
        assertEquals(1_950L, context.dataAvailableThroughEpochMillis)
    }

    @Test
    fun rejectsUnsupportedVersionsAndMissingIdentity() {
        assertRejected(validContext().copy(schemaVersion = 99))
        assertRejected(validContext().copy(evaluationId = " "))
        assertRejected(validContext().copy(portfolioId = ""))
        assertRejected(validContext().copy(instrumentId = " "))
    }

    @Test
    fun rejectsInvalidPriceCurrencyAndFutureData() {
        assertRejected(validContext().copy(referencePrice = BigDecimal.ZERO))
        assertRejected(validContext().copy(currency = "eur"))
        assertRejected(validContext().copy(priceObservedAtEpochMillis = 2_001))
        assertRejected(validContext().copy(dataAvailableThroughEpochMillis = 2_001))
        assertRejected(validContext().copy(inputs = listOf(
            validContext().inputs.single().copy(observedAtEpochMillis = 2_001)
        )))
    }

    @Test
    fun requiresAtLeastOneWellFormedInput() {
        assertRejected(validContext().copy(inputs = emptyList()))
        assertRejected(validContext().copy(inputs = listOf(
            validContext().inputs.single().copy(feature = " ")
        )))
    }

    private fun assertRejected(context: StrategyEvaluationContext) {
        try {
            StrategyEvaluationContextValidator.validate(context)
            fail("Expected invalid strategy evaluation context to be rejected")
        } catch (_: StrategySignalContractException) {
            // Expected contract rejection.
        }
    }
}
