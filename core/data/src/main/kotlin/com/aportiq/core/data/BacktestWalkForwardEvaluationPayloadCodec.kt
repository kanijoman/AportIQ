package com.aportiq.core.data

import com.aportiq.core.domain.BacktestWalkForwardEvaluationResult
import java.math.BigDecimal

/** Canonical, versioned serialization of all walk-forward fold and benchmark evidence. */
object BacktestWalkForwardEvaluationPayloadCodec {
    fun encode(evaluation: BacktestWalkForwardEvaluationResult): String = buildString {
        append("aportiq-walk-forward-evaluation-v1\n")
        val summary = evaluation.summary
        append(record("summary", listOf(
            decimal(summary.meanPortfolioTwr), decimal(summary.medianPortfolioTwr),
            decimal(summary.meanBenchmarkReturn), decimal(summary.meanExcessReturn),
            summary.portfolioTwrSampleStdDev.toString(), summary.foldCount.toString(),
            summary.testWindowsContiguous.toString(), summary.gapCount.toString(),
            summary.totalOosDurationMillis.toString(), evaluation.universeBasis.name,
            evaluation.survivorshipBiasRisk.toString()
        )))
        evaluation.folds.sortedBy { it.fold.foldIndex }.forEach { foldResult ->
            val fold = foldResult.fold
            append(record("fold", listOf(
                fold.foldIndex.toString(),
                fold.training.startInclusive.toString(), fold.training.endExclusive.toString(),
                fold.validation.startInclusive.toString(), fold.validation.endExclusive.toString(),
                fold.test.startInclusive.toString(), fold.test.endExclusive.toString(),
                foldResult.runResult.runId, foldResult.runResult.datasetFingerprint,
                BacktestExperimentPayloadCodec.encodeResult(foldResult.runResult),
                foldResult.benchmarkComparison.startAtEpochMillis.toString(),
                foldResult.benchmarkComparison.endAtEpochMillis.toString(),
                decimal(foldResult.benchmarkComparison.portfolioTwr),
                decimal(foldResult.benchmarkComparison.benchmarkReturn),
                decimal(foldResult.benchmarkComparison.excessReturn),
                foldResult.benchmarkComparison.benchmarkId,
                foldResult.benchmarkComparison.benchmarkVersion,
                foldResult.benchmarkComparison.baseCurrency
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
