package com.aportiq.core.data

import com.aportiq.core.domain.BacktestDataset
import com.aportiq.core.domain.BacktestDatasetIntegrity
import com.aportiq.core.domain.BacktestExecutionEngine
import com.aportiq.core.domain.BacktestRunRequest
import com.aportiq.core.domain.BacktestRunResult

/**
 * Publishes an already sealed dataset before running it, then persists the typed
 * engine result against the exact dataset fingerprint used for the run. Sealing is an
 * explicit publication step of the caller ([BacktestDatasetIntegrity.seal]): the runner
 * only verifies, so a dataset altered after sealing is rejected instead of re-sealed.
 */
class BacktestExperimentRunner(
    private val datasetDao: BacktestDatasetDao,
    private val experimentDao: BacktestExperimentDao
) {
    suspend fun runAndPersist(
        dataset: BacktestDataset,
        request: BacktestRunRequest,
        strategyId: String,
        strategyVersion: String,
        configurationFingerprint: String,
        createdAtEpochMillis: Long
    ): BacktestRunResult {
        require(strategyId.isNotBlank() && strategyVersion.isNotBlank())
        require(configurationFingerprint.isNotBlank() && createdAtEpochMillis >= 0L)
        BacktestDatasetIntegrity.verify(dataset)
        val canonical = BacktestDatasetIntegrity.canonicalContent(dataset)
        val manifest = dataset.manifest
        datasetDao.appendImmutable(
            BacktestDatasetEntity(
                datasetId = manifest.datasetId,
                datasetVersion = manifest.version,
                contentFingerprint = manifest.contentFingerprint,
                manifestPayload = listOf(
                    manifest.providerId, manifest.universeVersion, manifest.capturedAtEpochMillis,
                    manifest.priceBasis.name
                ).joinToString("|"),
                canonicalBarsPayload = canonical,
                capturedAtEpochMillis = manifest.capturedAtEpochMillis
            )
        )
        val result = BacktestExecutionEngine.run(dataset, request)
        require(result.datasetFingerprint == manifest.contentFingerprint) {
            "Engine result is not linked to the persisted dataset version"
        }
        experimentDao.appendImmutable(
            BacktestExperimentEntity(
                experimentId = request.runId,
                datasetId = manifest.datasetId,
                datasetVersion = manifest.version,
                datasetFingerprint = manifest.contentFingerprint,
                strategyId = strategyId,
                strategyVersion = strategyVersion,
                configurationFingerprint = configurationFingerprint,
                requestPayload = BacktestExperimentPayloadCodec.encodeRequest(request),
                resultPayload = BacktestExperimentPayloadCodec.encodeResult(result),
                createdAtEpochMillis = createdAtEpochMillis
            )
        )
        return result
    }
}
