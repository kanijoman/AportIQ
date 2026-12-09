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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import com.aportiq.core.domain.MarketSessionOverride
import com.aportiq.core.domain.MarketSessionOverrideType
import java.time.LocalDate
import java.time.LocalTime
import java.math.BigDecimal

@Entity(
    tableName = "market_price_observations",
    primaryKeys = ["instrumentId", "listingId", "currency", "observedAtEpochMillis", "receivedAtEpochMillis", "source", "basis"],
    indices = [
        Index(value = ["source", "instrumentId", "listingId", "observedAtEpochMillis"]),
        Index(value = ["receivedAtEpochMillis"])
    ]
)
data class MarketPriceObservationEntity(
    val instrumentId: String,
    /** Empty string preserves legacy observations without a known listing. */
    val listingId: String,
    val currency: String,
    val price: String,
    val observedAtEpochMillis: Long,
    val source: String,
    val basis: String,
    val receivedAtEpochMillis: Long,
    /** Units traded in the session as a plain decimal; null for prices stored before #291 or without volume. */
    val volume: String? = null
) {
    fun toDomain() = MarketPriceObservation(
        instrumentId = instrumentId,
        listingId = listingId.takeIf { it.isNotBlank() },
        currency = currency,
        price = price.toBigDecimal(),
        observedAtEpochMillis = observedAtEpochMillis,
        source = source,
        basis = MarketPriceBasis.valueOf(basis),
        receivedAtEpochMillis = receivedAtEpochMillis,
        volume = volume?.toBigDecimal()
    )

    companion object {
        fun fromDomain(observation: MarketPriceObservation) = MarketPriceObservationEntity(
            instrumentId = observation.instrumentId,
            listingId = observation.listingId.orEmpty(),
            currency = observation.currency,
            price = observation.price.toPlainString(),
            observedAtEpochMillis = observation.observedAtEpochMillis,
            source = observation.source,
            basis = observation.basis.name,
            receivedAtEpochMillis = observation.receivedAtEpochMillis,
            volume = observation.volume?.toPlainString()
        )
    }
}

@Dao
interface MarketPriceObservationDao {
    @Query("""
        SELECT * FROM market_price_observations
        WHERE instrumentId = :instrumentId
          AND listingId = :listingId
          AND currency = :currency
          AND observedAtEpochMillis = :observedAtEpochMillis
          AND receivedAtEpochMillis = :receivedAtEpochMillis
          AND source = :source
          AND basis = :basis
        LIMIT 1
    """)
    suspend fun findByIdentity(
        instrumentId: String,
        listingId: String,
        currency: String,
        observedAtEpochMillis: Long,
        receivedAtEpochMillis: Long,
        source: String,
        basis: String
    ): MarketPriceObservationEntity?

    @Query("""
        SELECT * FROM market_price_observations
        WHERE instrumentId = :instrumentId
          AND listingId = :listingId
          AND currency = :currency
          AND observedAtEpochMillis = :observedAtEpochMillis
          AND source = :source
          AND basis = :basis
        ORDER BY receivedAtEpochMillis DESC
        LIMIT 1
    """)
    suspend fun findLatestRevision(
        instrumentId: String,
        listingId: String,
        currency: String,
        observedAtEpochMillis: Long,
        source: String,
        basis: String
    ): MarketPriceObservationEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(observation: MarketPriceObservationEntity)

    /**
     * Replaying an unchanged close with a new receipt timestamp is a no-op.
     * A changed value for the same market timestamp is appended as a revision.
     * The transaction prevents concurrent syncs from creating duplicate
     * unchanged observations or bypassing the revision ordering check.
     */
    @androidx.room.Transaction
    suspend fun insertAll(observations: List<MarketPriceObservationEntity>): Int {
        var insertedCount = 0
        observations.forEach { observation ->
            val existingIdentity = findByIdentity(
                observation.instrumentId,
                observation.listingId,
                observation.currency,
                observation.observedAtEpochMillis,
                observation.receivedAtEpochMillis,
                observation.source,
                observation.basis
            )
            if (existingIdentity != null) {
                require(existingIdentity == observation) {
                    "Conflicting market price payload for an existing observation identity"
                }
                return@forEach
            }

            val latestRevision = findLatestRevision(
                observation.instrumentId,
                observation.listingId,
                observation.currency,
                observation.observedAtEpochMillis,
                observation.source,
                observation.basis
            )
            if (latestRevision != null && latestRevision.sameMarketValues(observation)) return@forEach
            if (latestRevision != null) {
                require(observation.receivedAtEpochMillis > latestRevision.receivedAtEpochMillis) {
                    "Market price revision receipt timestamp must increase"
                }
            }

            insert(observation)
            val persisted = findByIdentity(
                observation.instrumentId,
                observation.listingId,
                observation.currency,
                observation.observedAtEpochMillis,
                observation.receivedAtEpochMillis,
                observation.source,
                observation.basis
            )
            require(persisted == observation) {
                "Conflicting market price payload for an existing observation identity"
            }
            insertedCount++
        }
        return insertedCount
    }

    /** Every revision of one listing observed in [fromObservedAtEpochMillis, asOf] and received by asOf. */
    @Query("""
        SELECT * FROM market_price_observations
        WHERE source = :source AND instrumentId = :instrumentId AND listingId = :listingId AND currency = :currency
          AND observedAtEpochMillis >= :fromObservedAtEpochMillis
          AND observedAtEpochMillis <= :asOfEpochMillis
          AND receivedAtEpochMillis <= :asOfEpochMillis
        ORDER BY observedAtEpochMillis, receivedAtEpochMillis
    """)
    suspend fun getHistory(
        source: String,
        instrumentId: String,
        listingId: String,
        currency: String,
        fromObservedAtEpochMillis: Long,
        asOfEpochMillis: Long
    ): List<MarketPriceObservationEntity>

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
                AND newer.listingId = candidate.listingId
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
        ORDER BY candidate.instrumentId, candidate.listingId, candidate.currency, candidate.basis
    """)
    suspend fun getAsOf(
        source: String,
        asOfEpochMillis: Long,
        oldestAllowedEpochMillis: Long
    ): List<MarketPriceObservationEntity>
}


val MARKET_PRICE_MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE market_price_observations_v2 (
                instrumentId TEXT NOT NULL,
                listingId TEXT NOT NULL,
                currency TEXT NOT NULL,
                price TEXT NOT NULL,
                observedAtEpochMillis INTEGER NOT NULL,
                source TEXT NOT NULL,
                basis TEXT NOT NULL,
                receivedAtEpochMillis INTEGER NOT NULL,
                PRIMARY KEY(instrumentId, listingId, currency, observedAtEpochMillis, receivedAtEpochMillis, source, basis)
            )
        """.trimIndent())
        db.execSQL("""
            INSERT INTO market_price_observations_v2 (
                instrumentId, listingId, currency, price, observedAtEpochMillis,
                source, basis, receivedAtEpochMillis
            )
            SELECT instrumentId, '', currency, price, observedAtEpochMillis,
                source, basis, receivedAtEpochMillis
            FROM market_price_observations
        """.trimIndent())
        db.execSQL("DROP TABLE market_price_observations")
        db.execSQL("ALTER TABLE market_price_observations_v2 RENAME TO market_price_observations")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_market_price_observations_source_instrumentId_listingId_observedAtEpochMillis ON market_price_observations(source, instrumentId, listingId, observedAtEpochMillis)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_market_price_observations_receivedAtEpochMillis ON market_price_observations(receivedAtEpochMillis)")
    }
}



@Entity(
    tableName = "market_session_overrides",
    indices = [Index(value = ["exchangeCode", "sessionDate", "announcedAtEpochMillis", "recordedAtEpochMillis"])]
)
data class MarketSessionOverrideEntity(
    @PrimaryKey val id: String,
    val exchangeCode: String,
    val sessionDate: String,
    val type: String,
    val finalCloseTimeLocal: String?,
    val operatorBulletinUrl: String,
    val governmentDecreeUrl: String?,
    val announcedAtEpochMillis: Long,
    val recordedAtEpochMillis: Long
) {
    fun toDomain() = MarketSessionOverride(
        id = id,
        exchangeCode = exchangeCode,
        sessionDate = LocalDate.parse(sessionDate),
        type = MarketSessionOverrideType.valueOf(type),
        finalCloseTimeLocal = finalCloseTimeLocal?.let(LocalTime::parse),
        operatorBulletinUrl = operatorBulletinUrl,
        governmentDecreeUrl = governmentDecreeUrl,
        announcedAtEpochMillis = announcedAtEpochMillis,
        recordedAtEpochMillis = recordedAtEpochMillis
    )

    companion object {
        fun fromDomain(value: MarketSessionOverride) = MarketSessionOverrideEntity(
            id = value.id,
            exchangeCode = value.exchangeCode,
            sessionDate = value.sessionDate.toString(),
            type = value.type.name,
            finalCloseTimeLocal = value.finalCloseTimeLocal?.toString(),
            operatorBulletinUrl = value.operatorBulletinUrl,
            governmentDecreeUrl = value.governmentDecreeUrl,
            announcedAtEpochMillis = value.announcedAtEpochMillis,
            recordedAtEpochMillis = value.recordedAtEpochMillis
        )
    }
}

@Dao
interface MarketSessionOverrideDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(override: MarketSessionOverrideEntity)

    @Query("""
        SELECT * FROM market_session_overrides
        WHERE exchangeCode = :exchangeCode AND sessionDate = :sessionDate
        ORDER BY announcedAtEpochMillis DESC, recordedAtEpochMillis DESC, id DESC
        LIMIT 1
    """)
    suspend fun findLatest(exchangeCode: String, sessionDate: String): MarketSessionOverrideEntity?
}

/** Append-only official session exceptions, ordered by announcement/recording time. */
class MarketSessionOverrideRepository(private val dao: MarketSessionOverrideDao) {
    suspend fun record(override: MarketSessionOverride) {
        dao.insert(MarketSessionOverrideEntity.fromDomain(override))
    }

    suspend fun findLatest(exchangeCode: String, sessionDate: LocalDate): MarketSessionOverride? {
        require(exchangeCode.matches(Regex("[A-Z0-9]{4}"))) { "Market session overrides are keyed by MIC" }
        return dao.findLatest(exchangeCode, sessionDate.toString())?.toDomain()
    }
}


/** The close and the volume, compared as decimals: an identical replay is a no-op, any change is a revision. */
private fun MarketPriceObservationEntity.sameMarketValues(other: MarketPriceObservationEntity): Boolean =
    BigDecimal(price).compareTo(BigDecimal(other.price)) == 0 &&
        volume?.let(::BigDecimal)?.stripTrailingZeros() == other.volume?.let(::BigDecimal)?.stripTrailingZeros()

val MARKET_PRICE_MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS market_session_overrides (
                id TEXT NOT NULL PRIMARY KEY,
                exchangeCode TEXT NOT NULL,
                sessionDate TEXT NOT NULL,
                type TEXT NOT NULL,
                finalCloseTimeLocal TEXT,
                operatorBulletinUrl TEXT NOT NULL,
                governmentDecreeUrl TEXT,
                announcedAtEpochMillis INTEGER NOT NULL,
                recordedAtEpochMillis INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE INDEX IF NOT EXISTS index_market_session_overrides_exchangeCode_sessionDate_announcedAtEpochMillis_recordedAtEpochMillis
            ON market_session_overrides(exchangeCode, sessionDate, announcedAtEpochMillis, recordedAtEpochMillis)
        """.trimIndent())
    }
}

/** #291: EOD sessions keep their traded volume; existing rows have none (NULL). */
val MARKET_PRICE_MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE market_price_observations ADD COLUMN volume TEXT")
    }
}

/** The single list of migrations, shared by the app and the tests. */
val MARKET_PRICE_DATABASE_MIGRATIONS: Array<Migration> =
    arrayOf(MARKET_PRICE_MIGRATION_1_2, MARKET_PRICE_MIGRATION_2_3, MARKET_PRICE_MIGRATION_3_4)

@Database(
    entities = [MarketPriceObservationEntity::class, MarketSessionOverrideEntity::class],
    version = 4,
    exportSchema = true
)
abstract class MarketPriceObservationDatabase : RoomDatabase() {
    abstract fun marketPriceObservationDao(): MarketPriceObservationDao
    abstract fun marketSessionOverrideDao(): MarketSessionOverrideDao

    companion object {
        @Volatile private var INSTANCE: MarketPriceObservationDatabase? = null

        fun get(context: Context): MarketPriceObservationDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                MarketPriceObservationDatabase::class.java,
                "aportiq-market-prices.db"
            ).addMigrations(*MARKET_PRICE_DATABASE_MIGRATIONS).build().also { INSTANCE = it }
        }
    }
}

/**
 * Validated persistence boundary for normalized market prices. It deliberately
 * does not fetch prices or choose providers; those concerns remain upstream.
 */
class MarketPriceObservationRepository(private val dao: MarketPriceObservationDao) {
    suspend fun save(observations: List<MarketPriceObservation>): Int {
        if (observations.isEmpty()) return 0
        observations.forEach(::validate)

        val keys = observations.map {
            listOf(
                it.instrumentId,
                it.listingId,
                it.currency,
                it.observedAtEpochMillis,
                it.receivedAtEpochMillis,
                it.source,
                it.basis
            )
        }
        require(keys.size == keys.toSet().size) { "Duplicate market price observations in one batch" }

        return dao.insertAll(observations.map(MarketPriceObservationEntity::fromDomain))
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

    suspend fun historyAsOf(
        source: String,
        instrumentId: String,
        listingId: String,
        currency: String,
        fromObservedAtEpochMillis: Long,
        asOfEpochMillis: Long
    ): List<MarketPriceObservation> {
        require(source.isNotBlank() && instrumentId.isNotBlank() && listingId.isNotBlank()) {
            "Source, instrument and listing are required"
        }
        require(fromObservedAtEpochMillis in 0L..asOfEpochMillis) { "History window is invalid" }
        return dao.getHistory(source, instrumentId, listingId, currency, fromObservedAtEpochMillis, asOfEpochMillis)
            .map { it.toDomain() }
    }

    private fun validate(observation: MarketPriceObservation) {
        require(observation.instrumentId.isNotBlank()) { "Instrument ID is required" }
        val listingId = observation.listingId
        require(listingId == null || listingId.isNotBlank()) { "Listing ID cannot be blank" }
        require(observation.currency.matches(Regex("[A-Z]{3}"))) { "Invalid market price currency" }
        require(observation.price.signum() > 0) { "Market price must be positive" }
        require(observation.volume.let { it == null || it.signum() >= 0 }) { "Traded volume cannot be negative" }
        require(observation.source.isNotBlank()) { "Market price source is required" }
        require(observation.observedAtEpochMillis >= 0L) { "Market price observation timestamp is invalid" }
        require(observation.receivedAtEpochMillis >= observation.observedAtEpochMillis) {
            "Market price received timestamp cannot predate its observation"
        }
    }
}
