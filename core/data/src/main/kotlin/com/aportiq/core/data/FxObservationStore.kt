package com.aportiq.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.FxRateType

/**
 * Append-only-by-observation FX cache. The natural key allows a provider to
 * correct/re-publish the same pair, type and observation time without
 * creating duplicate rows; receivedAt records when that revision arrived.
 */
@Entity(
    tableName = "fx_observations",
    primaryKeys = ["baseCurrency", "quoteCurrency", "observedAtEpochMillis", "receivedAtEpochMillis", "source", "rateType"],
    indices = [
        Index(value = ["source", "rateType", "observedAtEpochMillis"]),
        Index(value = ["receivedAtEpochMillis"])
    ]
)
data class FxObservationEntity(
    val baseCurrency: String,
    val quoteCurrency: String,
    val rate: String,
    val observedAtEpochMillis: Long,
    val receivedAtEpochMillis: Long,
    val source: String,
    val rateType: String
) {
    fun toDomain() = FxObservation(
        baseCurrency = baseCurrency,
        quoteCurrency = quoteCurrency,
        rate = rate.toBigDecimal(),
        observedAtEpochMillis = observedAtEpochMillis,
        source = source,
        rateType = FxRateType.valueOf(rateType),
        receivedAtEpochMillis = receivedAtEpochMillis
    )

    companion object {
        fun fromDomain(observation: FxObservation) = FxObservationEntity(
            baseCurrency = observation.baseCurrency,
            quoteCurrency = observation.quoteCurrency,
            rate = observation.rate.toPlainString(),
            observedAtEpochMillis = observation.observedAtEpochMillis,
            receivedAtEpochMillis = observation.receivedAtEpochMillis,
            source = observation.source,
            rateType = observation.rateType.name
        )
    }
}

@Dao
interface FxObservationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(observations: List<FxObservationEntity>)

    /**
     * Point-in-time query: neither the market timestamp nor the ingestion
     * timestamp may be later than the valuation instant. If a provider
     * republishes an observation, only its latest revision received by the
     * valuation instant is exposed; earlier revisions remain stored.
     */
    @Query("""
        SELECT * FROM fx_observations
        WHERE source = :source
          AND rateType = :rateType
          AND observedAtEpochMillis <= :asOfEpochMillis
          AND observedAtEpochMillis >= :oldestAllowedEpochMillis
          AND receivedAtEpochMillis <= :asOfEpochMillis
          AND NOT EXISTS (
              SELECT 1 FROM fx_observations newer
              WHERE newer.baseCurrency = fx_observations.baseCurrency
                AND newer.quoteCurrency = fx_observations.quoteCurrency
                AND newer.observedAtEpochMillis = fx_observations.observedAtEpochMillis
                AND newer.source = fx_observations.source
                AND newer.rateType = fx_observations.rateType
                AND newer.receivedAtEpochMillis > fx_observations.receivedAtEpochMillis
                AND newer.receivedAtEpochMillis <= :asOfEpochMillis
          )
        ORDER BY observedAtEpochMillis DESC, receivedAtEpochMillis DESC
    """)
    suspend fun getAsOf(
        source: String,
        rateType: String,
        asOfEpochMillis: Long,
        oldestAllowedEpochMillis: Long
    ): List<FxObservationEntity>

    @Query("SELECT COUNT(*) FROM fx_observations")
    suspend fun count(): Int
}

@Database(entities = [FxObservationEntity::class], version = 1, exportSchema = true)
abstract class FxObservationDatabase : RoomDatabase() {
    abstract fun fxObservationDao(): FxObservationDao

    companion object {
        @Volatile private var INSTANCE: FxObservationDatabase? = null

        fun get(context: Context): FxObservationDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                FxObservationDatabase::class.java,
                "aportiq-fx.db"
            ).build().also { INSTANCE = it }
        }
    }
}

/**
 * Provider-neutral persistence boundary. Adapters only supply normalized
 * observations; the repository owns validation and point-in-time retrieval.
 */
class FxObservationRepository(private val dao: FxObservationDao) {
    suspend fun save(observations: List<FxObservation>) {
        if (observations.isEmpty()) return
        observations.forEach(::validate)
        val keys = observations.map {
            listOf(it.baseCurrency, it.quoteCurrency, it.observedAtEpochMillis, it.receivedAtEpochMillis, it.source, it.rateType)
        }
        require(keys.size == keys.toSet().size) { "Duplicate FX observations in one batch" }
        dao.upsertAll(observations.map(FxObservationEntity::fromDomain))
    }

    suspend fun observationsAsOf(
        source: String,
        rateType: FxRateType,
        asOfEpochMillis: Long,
        maxAgeMillis: Long
    ): List<FxObservation> {
        require(source.isNotBlank()) { "FX source is required" }
        require(maxAgeMillis >= 0) { "Maximum FX age cannot be negative" }
        val oldestAllowed = if (asOfEpochMillis < Long.MIN_VALUE + maxAgeMillis) {
            Long.MIN_VALUE
        } else {
            asOfEpochMillis - maxAgeMillis
        }
        return dao.getAsOf(source, rateType.name, asOfEpochMillis, oldestAllowed).map { it.toDomain() }
    }

    private fun validate(observation: FxObservation) {
        require(observation.baseCurrency.matches(Regex("[A-Z]{3}"))) { "Invalid FX base currency" }
        require(observation.quoteCurrency.matches(Regex("[A-Z]{3}"))) { "Invalid FX quote currency" }
        require(observation.baseCurrency != observation.quoteCurrency) { "FX currencies must differ" }
        require(observation.rate.signum() > 0) { "FX rate must be positive" }
        require(observation.source.isNotBlank()) { "FX source is required" }
        require(observation.observedAtEpochMillis >= 0) { "FX observation timestamp is invalid" }
        require(observation.receivedAtEpochMillis >= observation.observedAtEpochMillis) {
            "FX received timestamp cannot predate its observation"
        }
    }
}
