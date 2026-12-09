package com.aportiq.core.data

import com.aportiq.core.domain.BacktestDataset
import com.aportiq.core.domain.BacktestDatasetIntegrity
import com.aportiq.core.domain.BacktestWalkForwardEvaluationResult

/**
 * Persists walk-forward results only when the exact immutable dataset version
 * has already been published. Evaluation evidence is append-only and tied to
 * the dataset fingerprint and strategy/configuration versions.
 */
class BacktestWalkForwardEvaluationStore(
    private val datasetDao: BacktestDatasetDao,
    private val evaluationDao: BacktestWalkForwardEvaluationDao
) {
    suspend fun appendImmutable(
        dataset: BacktestDataset,
        evaluationId: String,
        evaluation: BacktestWalkForwardEvaluationResult,
        strategyId: String,
        strategyVersion: String,
        configurationFingerprint: String,
        createdAtEpochMillis: Long
    ): Boolean {
        require(evaluationId.isNotBlank())
        require(strategyId.isNotBlank() && strategyVersion.isNotBlank())
        require(configurationFingerprint.isNotBlank() && createdAtEpochMillis >= 0L)
        BacktestDatasetIntegrity.verify(dataset)
        val manifest = dataset.manifest
        val persistedDataset = requireNotNull(datasetDao.get(manifest.datasetId, manifest.version)) {
            "Walk-forward evaluation requires a previously persisted immutable dataset"
        }
        require(persistedDataset.contentFingerprint == manifest.contentFingerprint) {
            "Persisted dataset fingerprint does not match the evaluation dataset"
        }
        require(evaluation.universeBasis == manifest.universeBasis &&
            evaluation.universeBasis.name == "POINT_IN_TIME_MEMBERSHIP" &&
            !evaluation.survivorshipBiasRisk) {
            "Persisted walk-forward evidence requires a verified point-in-time universe"
        }
        require(evaluation.folds.isNotEmpty() &&
            evaluation.summary.foldCount == evaluation.folds.size &&
            evaluation.folds.map { it.fold.foldIndex }.distinct().size == evaluation.folds.size &&
            evaluation.folds.all {
                it.runResult.datasetFingerprint == manifest.contentFingerprint &&
                    it.benchmarkComparison.startAtEpochMillis == it.fold.test.startInclusive &&
                    it.benchmarkComparison.endAtEpochMillis == it.fold.test.endExclusive - 1L
            }) {
            "Every fold result must reference the exact persisted dataset fingerprint"
        }
        require(evaluation.folds.all {
            it.runResult.universeBasis == manifest.universeBasis && !it.runResult.survivorshipBiasRisk
        }) {
            "Every fold run must declare the dataset's point-in-time universe without survivorship risk"
        }
        val coverageStart = requireNotNull(manifest.universeCoverageStartAtEpochMillis)
        val coverageEnd = requireNotNull(manifest.universeCoverageEndExclusiveEpochMillis)
        require(evaluation.folds.all { result ->
            listOf(result.fold.training, result.fold.validation, result.fold.test).all {
                it.startInclusive >= coverageStart && it.endExclusive <= coverageEnd
            }
        }) {
            "Train, validation and test windows must lie within the dataset universe coverage"
        }
        return evaluationDao.appendImmutable(
            BacktestWalkForwardEvaluationEntity(
                evaluationId = evaluationId,
                datasetId = manifest.datasetId,
                datasetVersion = manifest.version,
                datasetFingerprint = manifest.contentFingerprint,
                strategyId = strategyId,
                strategyVersion = strategyVersion,
                configurationFingerprint = configurationFingerprint,
                evaluationPayload = BacktestWalkForwardEvaluationPayloadCodec.encode(evaluation),
                createdAtEpochMillis = createdAtEpochMillis
            )
        )
    }
}
