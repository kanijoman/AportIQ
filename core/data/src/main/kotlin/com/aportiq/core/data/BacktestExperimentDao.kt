package com.aportiq.core.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

/**
 * Immutable evidence for one historical experiment. Payloads are versioned by
 * their callers; this row never stores credentials or external account data.
 */
@Entity(
    tableName = "backtest_experiments",
    indices = [
        Index(value = ["datasetId", "datasetVersion", "createdAtEpochMillis"]),
        Index(value = ["strategyId", "strategyVersion", "createdAtEpochMillis"])
    ]
)
data class BacktestExperimentEntity(
    @PrimaryKey val experimentId: String,
    val datasetId: String,
    val datasetVersion: String,
    val datasetFingerprint: String,
    val strategyId: String,
    val strategyVersion: String,
    val configurationFingerprint: String,
    val requestPayload: String,
    val resultPayload: String,
    val createdAtEpochMillis: Long
) {
    fun validate() {
        require(experimentId.isNotBlank()) { "Experiment ID is required" }
        require(datasetId.isNotBlank() && datasetVersion.isNotBlank()) { "Dataset identity is required" }
        require(datasetFingerprint.isNotBlank()) { "Dataset fingerprint is required" }
        require(strategyId.isNotBlank() && strategyVersion.isNotBlank()) { "Strategy identity is required" }
        require(configurationFingerprint.isNotBlank()) { "Configuration fingerprint is required" }
        require(requestPayload.isNotBlank() && resultPayload.isNotBlank()) { "Experiment payloads are required" }
        require(createdAtEpochMillis >= 0L) { "Experiment timestamp is invalid" }
    }
}

@Dao
interface BacktestExperimentDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertExperiment(record: BacktestExperimentEntity)

    @Query("SELECT * FROM backtest_experiments WHERE experimentId = :experimentId LIMIT 1")
    suspend fun getById(experimentId: String): BacktestExperimentEntity?

    @Query("""
        SELECT * FROM backtest_experiments
        WHERE datasetId = :datasetId AND datasetVersion = :datasetVersion
        ORDER BY createdAtEpochMillis ASC, experimentId ASC
    """)
    suspend fun listForDataset(datasetId: String, datasetVersion: String): List<BacktestExperimentEntity>

    @Query("""
        SELECT * FROM backtest_experiments
        WHERE strategyId = :strategyId AND strategyVersion = :strategyVersion
        ORDER BY createdAtEpochMillis ASC, experimentId ASC
    """)
    suspend fun listForStrategy(strategyId: String, strategyVersion: String): List<BacktestExperimentEntity>

    /**
     * Replaying the same experiment ID and exact evidence is idempotent.
     * Reusing an ID for different evidence is a hard conflict, never an update.
     */
    @Transaction
    suspend fun appendImmutable(record: BacktestExperimentEntity): Boolean {
        record.validate()
        val existing = getById(record.experimentId)
        if (existing != null) {
            require(existing == record) { "Experiment ID was reused with different evidence" }
            return false
        }
        insertExperiment(record)
        return true
    }
}
