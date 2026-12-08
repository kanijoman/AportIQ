package com.aportiq.core.data

import com.aportiq.core.domain.BacktestDataset
import com.aportiq.core.domain.BacktestDatasetIntegrity
import com.aportiq.core.domain.BacktestExecutionEngine
import com.aportiq.core.domain.BacktestRunRequest
import com.aportiq.core.domain.BacktestRunResult

/**
 * Publishes a content-sealed dataset before running it, then persists the typed
 * engine result against the exact dataset fingerprint used for the run.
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
        val sealed = BacktestDatasetIntegrity.seal(dataset)
        BacktestDatasetIntegrity.verify(sealed)
        val canonical = BacktestDatasetIntegrity.canonicalContent(sealed)
        val manifest = sealed.manifest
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
        val result = BacktestExecutionEngine.run(sealed, request)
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
