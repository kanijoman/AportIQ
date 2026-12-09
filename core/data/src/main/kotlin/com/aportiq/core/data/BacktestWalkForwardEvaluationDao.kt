package com.aportiq.core.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

/** Immutable evidence for one complete walk-forward evaluation. */
@Entity(
    tableName = "backtest_walk_forward_evaluations",
    indices = [
        Index(value = ["datasetId", "datasetVersion", "createdAtEpochMillis"]),
        Index(value = ["strategyId", "strategyVersion", "createdAtEpochMillis"])
    ]
)
data class BacktestWalkForwardEvaluationEntity(
    @PrimaryKey val evaluationId: String,
    val datasetId: String,
    val datasetVersion: String,
    val datasetFingerprint: String,
    val strategyId: String,
    val strategyVersion: String,
    val configurationFingerprint: String,
    val evaluationPayload: String,
    val createdAtEpochMillis: Long
) {
    fun validate() {
        require(evaluationId.isNotBlank())
        require(datasetId.isNotBlank() && datasetVersion.isNotBlank())
        require(datasetFingerprint.matches(Regex("sha256:[0-9a-f]{64}")))
        require(strategyId.isNotBlank() && strategyVersion.isNotBlank())
        require(configurationFingerprint.isNotBlank() && evaluationPayload.isNotBlank())
        require(evaluationPayload.startsWith("aportiq-walk-forward-evaluation-v1\n"))
        require(createdAtEpochMillis >= 0L)
    }
}

@Dao
interface BacktestWalkForwardEvaluationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: BacktestWalkForwardEvaluationEntity)

    @Query("SELECT * FROM backtest_walk_forward_evaluations WHERE evaluationId = :evaluationId LIMIT 1")
    suspend fun getById(evaluationId: String): BacktestWalkForwardEvaluationEntity?

    @Query("""
        SELECT * FROM backtest_walk_forward_evaluations
        WHERE datasetId = :datasetId AND datasetVersion = :datasetVersion
        ORDER BY createdAtEpochMillis ASC, evaluationId ASC
    """)
    suspend fun listForDataset(datasetId: String, datasetVersion: String): List<BacktestWalkForwardEvaluationEntity>

    @Query("""
        SELECT * FROM backtest_walk_forward_evaluations
        WHERE strategyId = :strategyId AND strategyVersion = :strategyVersion
        ORDER BY createdAtEpochMillis ASC, evaluationId ASC
    """)
    suspend fun listForStrategy(strategyId: String, strategyVersion: String): List<BacktestWalkForwardEvaluationEntity>

    /** Exact replay is idempotent; reusing an ID for different evidence is rejected. */
    @Transaction
    suspend fun appendImmutable(record: BacktestWalkForwardEvaluationEntity): Boolean {
        record.validate()
        val existing = getById(record.evaluationId)
        if (existing != null) {
            require(existing == record) { "Walk-forward evaluation ID was reused with different evidence" }
            return false
        }
        insert(record)
        return true
    }
}
