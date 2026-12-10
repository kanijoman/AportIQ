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
import androidx.room.Transaction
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
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(observation: FxObservationEntity)

    @Query("""
        SELECT * FROM fx_observations
        WHERE baseCurrency = :baseCurrency
          AND quoteCurrency = :quoteCurrency
          AND observedAtEpochMillis = :observedAtEpochMillis
          AND receivedAtEpochMillis = :receivedAtEpochMillis
          AND source = :source
          AND rateType = :rateType
        LIMIT 1
    """)
    suspend fun findByIdentity(
        baseCurrency: String,
        quoteCurrency: String,
        observedAtEpochMillis: Long,
        receivedAtEpochMillis: Long,
        source: String,
        rateType: String
    ): FxObservationEntity?

    /** Latest revision of one observation (same pair, time, source and type) received up to [receivedAtEpochMillis]. */
    @Query("""
        SELECT * FROM fx_observations
        WHERE baseCurrency = :baseCurrency
          AND quoteCurrency = :quoteCurrency
          AND observedAtEpochMillis = :observedAtEpochMillis
          AND source = :source
          AND rateType = :rateType
          AND receivedAtEpochMillis <= :receivedAtEpochMillis
        ORDER BY receivedAtEpochMillis DESC
        LIMIT 1
    """)
    suspend fun findLatestRevision(
        baseCurrency: String,
        quoteCurrency: String,
        observedAtEpochMillis: Long,
        receivedAtEpochMillis: Long,
        source: String,
        rateType: String
    ): FxObservationEntity?

    /**
     * Append atomically: an identical replay is idempotent, while a different
     * payload for an existing natural identity is rejected without replacing
     * the original observation. Re-downloading a rate that has not changed since
     * its latest revision adds no row (the first reception is kept), so repeated
     * syncs over a long window do not grow the history; only real corrections do.
     */
    @Transaction
    suspend fun appendOnly(observations: List<FxObservationEntity>) {
        observations.forEach { observation ->
            val existing = findByIdentity(
                observation.baseCurrency,
                observation.quoteCurrency,
                observation.observedAtEpochMillis,
                observation.receivedAtEpochMillis,
                observation.source,
                observation.rateType
            )
            if (existing == null) {
                val latest = findLatestRevision(
                    observation.baseCurrency,
                    observation.quoteCurrency,
                    observation.observedAtEpochMillis,
                    observation.receivedAtEpochMillis,
                    observation.source,
                    observation.rateType
                )
                val unchanged = latest != null &&
                    latest.rate.toBigDecimal().compareTo(observation.rate.toBigDecimal()) == 0
                if (!unchanged) insert(observation)
            } else {
                require(existing.rate.toBigDecimal().compareTo(observation.rate.toBigDecimal()) == 0) {
                    "Conflicting FX payload for an existing observation identity"
                }
            }
        }
    }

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

    /**
     * Returns all eligible provider/type candidates for policy-level selection.
     * Only the latest revision already received at the requested instant is
     * exposed for each pair, source, rate type and market observation time.
     */
    @Query("""
        SELECT * FROM fx_observations
        WHERE observedAtEpochMillis <= :asOfEpochMillis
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
        ORDER BY observedAtEpochMillis DESC, rateType ASC, source ASC, receivedAtEpochMillis DESC
    """)
    suspend fun getAllAsOf(
        asOfEpochMillis: Long,
        oldestAllowedEpochMillis: Long
    ): List<FxObservationEntity>


    /**
     * Returns all retained revisions received by the valuation instant.
     * Transaction-date calculations must keep older revisions: the domain
     * calculator filters them against each event timestamp independently.
     */
    @Query("""
        SELECT * FROM fx_observations
        WHERE observedAtEpochMillis <= :asOfEpochMillis
          AND receivedAtEpochMillis <= :asOfEpochMillis
        ORDER BY observedAtEpochMillis DESC, receivedAtEpochMillis DESC
    """)
    suspend fun getAllReceivedBy(asOfEpochMillis: Long): List<FxObservationEntity>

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
        dao.appendOnly(observations.map(FxObservationEntity::fromDomain))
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

    /**
     * Retrieves all point-in-time candidates across providers and rate types.
     * Provider/type preference belongs to the domain selection policy, not
     * the persistence layer.
     */
    suspend fun observationsAsOf(
        asOfEpochMillis: Long,
        maxAgeMillis: Long
    ): List<FxObservation> {
        require(asOfEpochMillis >= 0) { "FX as-of timestamp is invalid" }
        require(maxAgeMillis >= 0) { "Maximum FX age cannot be negative" }
        val oldestAllowed = if (asOfEpochMillis < Long.MIN_VALUE + maxAgeMillis) {
            Long.MIN_VALUE
        } else {
            asOfEpochMillis - maxAgeMillis
        }
        return dao.getAllAsOf(asOfEpochMillis, oldestAllowed).map { it.toDomain() }
    }


    /**
     * Returns all revisions already received by an instant, without collapsing
     * them. This is required to select the revision that was known at each
     * historical trade/flow timestamp.
     */
    suspend fun observationsReceivedBy(asOfEpochMillis: Long): List<FxObservation> {
        require(asOfEpochMillis >= 0L) { "FX as-of timestamp is invalid" }
        return dao.getAllReceivedBy(asOfEpochMillis).map { it.toDomain() }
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
