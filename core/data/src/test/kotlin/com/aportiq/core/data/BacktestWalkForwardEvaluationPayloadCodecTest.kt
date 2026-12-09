package com.aportiq.core.data

import com.aportiq.core.domain.*
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BacktestWalkForwardEvaluationPayloadCodecTest {
    @Test fun encodingIsVersionedAndPreservesEveryFoldAndComparison() {
        val encoded = BacktestWalkForwardEvaluationPayloadCodec.encode(evaluation())
        assertTrue(encoded.startsWith("aportiq-walk-forward-evaluation-v1\n"))
        assertTrue(encoded.contains("fold"))
        assertTrue(encoded.contains("benchmark-v2"))
        assertTrue(encoded.contains("0.12"))
        assertTrue(encoded.contains("sha256:dataset"))
    }

    @Test fun encodingIsDeterministicAndNormalizesDecimalScale() {
        val first = evaluation()
        val second = first.copy(summary = first.summary.copy(
            meanPortfolioTwr = BigDecimal("0.1200"),
            medianPortfolioTwr = BigDecimal("0.12000")
        ))
        assertEquals(
            BacktestWalkForwardEvaluationPayloadCodec.encode(first),
            BacktestWalkForwardEvaluationPayloadCodec.encode(second)
        )
    }

    private fun evaluation(): BacktestWalkForwardEvaluationResult {
        val fold = BacktestWalkForwardFold(
            0, BacktestTimeWindow(0, 100), BacktestTimeWindow(110, 150),
            BacktestTimeWindow(160, 200)
        )
        val run = BacktestRunResult(
            runId = "experiment-fold-0", datasetFingerprint = "sha256:dataset",
            fills = emptyList(), unfilledIntentIds = emptyList(),
            endingCash = BigDecimal("112"), totalCostsBase = BigDecimal.ZERO,
            openPositions = emptyList(), realizedPnlBase = BigDecimal.ZERO,
            endingEquityBase = BigDecimal("112")
        )
        val comparison = BenchmarkComparisonResult(
            160, 199, BigDecimal("0.12"), BigDecimal("0.08"), BigDecimal("0.04"),
            "global", "benchmark-v2", "USD"
        )
        return BacktestWalkForwardEvaluationResult(
            folds = listOf(BacktestWalkForwardFoldResult(fold, run, comparison)),
            universeBasis = BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP,
            survivorshipBiasRisk = false,
            summary = BacktestWalkForwardSummary(
                BigDecimal("0.12"), BigDecimal("0.12"), BigDecimal("0.08"),
                BigDecimal("0.04"), 0.0, 1, true, 0, 40
            )
        )
    }
}
