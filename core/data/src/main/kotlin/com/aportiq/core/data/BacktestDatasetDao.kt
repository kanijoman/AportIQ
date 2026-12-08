package com.aportiq.core.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

@Entity(tableName = "backtest_datasets", primaryKeys = ["datasetId", "datasetVersion"])
data class BacktestDatasetEntity(
    val datasetId: String,
    val datasetVersion: String,
    val contentFingerprint: String,
    val manifestPayload: String,
    val canonicalBarsPayload: String,
    val capturedAtEpochMillis: Long
) {
    fun validate() {
        require(datasetId.isNotBlank() && datasetVersion.isNotBlank())
        require(contentFingerprint.matches(Regex("sha256:[0-9a-f]{64}")))
        require(manifestPayload.isNotBlank() && canonicalBarsPayload.isNotBlank())
        require(capturedAtEpochMillis >= 0L)
    }
}

@Dao
interface BacktestDatasetDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: BacktestDatasetEntity)

    @Query("SELECT * FROM backtest_datasets WHERE datasetId = :datasetId AND datasetVersion = :datasetVersion LIMIT 1")
    suspend fun get(datasetId: String, datasetVersion: String): BacktestDatasetEntity?

    @Transaction
    suspend fun appendImmutable(record: BacktestDatasetEntity): Boolean {
        record.validate()
        val existing = get(record.datasetId, record.datasetVersion)
        if (existing != null) {
            require(existing == record) { "Dataset version already exists with different content" }
            return false
        }
        insert(record)
        return true
    }
}
