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
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import java.math.BigDecimal

@Entity(
    tableName = "market_price_observations",
    primaryKeys = ["instrumentId", "currency", "observedAtEpochMillis", "receivedAtEpochMillis", "source", "basis"],
    indices = [
        Index(value = ["source", "instrumentId", "observedAtEpochMillis"]),
        Index(value = ["receivedAtEpochMillis"])
    ]
)
data class MarketPriceObservationEntity(
    val instrumentId: String,
    val currency: String,
    val price: String,
    val observedAtEpochMillis: Long,
    val source: String,
    val basis: String,
    val receivedAtEpochMillis: Long
) {
    fun toDomain() = MarketPriceObservation(
        instrumentId = instrumentId,
        currency = currency,
        price = price.toBigDecimal(),
        observedAtEpochMillis = observedAtEpochMillis,
        source = source,
        basis = MarketPriceBasis.valueOf(basis),
        receivedAtEpochMillis = receivedAtEpochMillis
    )

    companion object {
        fun fromDomain(observation: MarketPriceObservation) = MarketPriceObservationEntity(
            instrumentId = observation.instrumentId,
            currency = observation.currency,
            price = observation.price.toPlainString(),
            observedAtEpochMillis = observation.observedAtEpochMillis,
            source = observation.source,
            basis = observation.basis.name,
            receivedAtEpochMillis = observation.receivedAtEpochMillis
        )
    }
}

@Dao
interface MarketPriceObservationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(observations: List<MarketPriceObservationEntity>)

    /**
     * Returns the newest eligible market observation per instrument/currency/
     * adjustment basis. A later provider revision only supersedes an earlier
     * revision of the same market timestamp when it was already received
     * at the valuation instant.
     */
    @Query("""
        SELECT * FROM market_price_observations candidate
        WHERE candidate.source = :source
          AND candidate.observedAtEpochMillis <= :asOfEpochMillis
          AND candidate.observedAtEpochMillis >= :oldestAllowedEpochMillis
          AND candidate.receivedAtEpochMillis <= :asOfEpochMillis
          AND NOT EXISTS (
              SELECT 1 FROM market_price_observations newer
              WHERE newer.instrumentId = candidate.instrumentId
                AND newer.currency = candidate.currency
                AND newer.source = candidate.source
                AND newer.basis = candidate.basis
                AND newer.observedAtEpochMillis <= :asOfEpochMillis
                AND newer.receivedAtEpochMillis <= :asOfEpochMillis
                AND (
                    newer.observedAtEpochMillis > candidate.observedAtEpochMillis
                    OR (
                        newer.observedAtEpochMillis = candidate.observedAtEpochMillis
                        AND newer.receivedAtEpochMillis > candidate.receivedAtEpochMillis
                    )
                )
          )
        ORDER BY candidate.instrumentId, candidate.currency, candidate.basis
    """)
    suspend fun getAsOf(
        source: String,
        asOfEpochMillis: Long,
        oldestAllowedEpochMillis: Long
    ): List<MarketPriceObservationEntity>
}

@Database(
    entities = [MarketPriceObservationEntity::class],
    version = 1,
    exportSchema = true
)
abstract class MarketPriceObservationDatabase : RoomDatabase() {
    abstract fun marketPriceObservationDao(): MarketPriceObservationDao

    companion object {
        @Volatile private var INSTANCE: MarketPriceObservationDatabase? = null

        fun get(context: Context): MarketPriceObservationDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                MarketPriceObservationDatabase::class.java,
                "aportiq-market-prices.db"
            ).build().also { INSTANCE = it }
        }
    }
}

/**
 * Validated persistence boundary for normalized market prices. It deliberately
 * does not fetch prices or choose providers; those concerns remain upstream.
 */
class MarketPriceObservationRepository(private val dao: MarketPriceObservationDao) {
    @Transaction
    suspend fun save(observations: List<MarketPriceObservation>) {
        if (observations.isEmpty()) return
        observations.forEach(::validate)

        val keys = observations.map {
            listOf(
                it.instrumentId,
                it.currency,
                it.observedAtEpochMillis,
                it.receivedAtEpochMillis,
                it.source,
                it.basis
            )
        }
        require(keys.size == keys.toSet().size) { "Duplicate market price observations in one batch" }

        dao.insertAll(observations.map(MarketPriceObservationEntity::fromDomain))
    }

    suspend fun observationsAsOf(
        source: String,
        asOfEpochMillis: Long,
        maxAgeMillis: Long
    ): List<MarketPriceObservation> {
        require(source.isNotBlank()) { "Market price source is required" }
        require(asOfEpochMillis >= 0L) { "Valuation timestamp cannot be negative" }
        require(maxAgeMillis >= 0L) { "Maximum market price age cannot be negative" }
        val oldestAllowed = if (asOfEpochMillis < Long.MIN_VALUE + maxAgeMillis) {
            Long.MIN_VALUE
        } else {
            asOfEpochMillis - maxAgeMillis
        }
        return dao.getAsOf(source, asOfEpochMillis, oldestAllowed).map { it.toDomain() }
    }

    private fun validate(observation: MarketPriceObservation) {
        require(observation.instrumentId.isNotBlank()) { "Instrument ID is required" }
        require(observation.currency.matches(Regex("[A-Z]{3}"))) { "Invalid market price currency" }
        require(observation.price.signum() > 0) { "Market price must be positive" }
        require(observation.source.isNotBlank()) { "Market price source is required" }
        require(observation.observedAtEpochMillis >= 0L) { "Market price observation timestamp is invalid" }
        require(observation.receivedAtEpochMillis >= observation.observedAtEpochMillis) {
            "Market price received timestamp cannot predate its observation"
        }
    }
}
