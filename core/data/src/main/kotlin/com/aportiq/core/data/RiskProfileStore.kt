package com.aportiq.core.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.RiskProfile
import com.aportiq.core.domain.RiskProfileResolver
import com.aportiq.core.domain.RiskProfileSnapshot
import com.aportiq.core.domain.RiskProfileStatus
import com.aportiq.core.domain.RiskProfileValidator

/** One immutable version of a risk profile (#286): a change is a new version, never an update of a used one. */
@Entity(
    tableName = "risk_profiles",
    primaryKeys = ["profileId", "version"],
    foreignKeys = [ForeignKey(entity = PortfolioEntity::class, parentColumns = ["id"], childColumns = ["portfolioId"])],
    indices = [Index("portfolioId")]
)
data class RiskProfileEntity(
    val profileId: String,
    val version: Int,
    val status: String,
    val portfolioId: String,
    val strategyId: String?,
    val baseCurrency: String,
    val maxRiskPerTradePct: String,
    val maxOrderExposurePct: String,
    val maxInstrumentExposurePct: String,
    val maxPortfolioExposurePct: String,
    val maxDailyLossPct: String,
    val maxDrawdownPct: String,
    val maxDataAgeMillis: Long,
    val maxPriceDeviationBps: String,
    val maxOrdersPerWindow: Int,
    val orderWindowMillis: Long,
    val profitTargetPct: String?,
    val profitTargetNetOfCosts: Boolean,
    val recordedAtEpochMillis: Long
) {
    fun toDomain() = RiskProfile(
        profileId = profileId, version = version, status = RiskProfileStatus.valueOf(status),
        portfolioId = portfolioId, strategyId = strategyId, baseCurrency = baseCurrency,
        maxRiskPerTradePct = maxRiskPerTradePct.toBigDecimal(),
        maxOrderExposurePct = maxOrderExposurePct.toBigDecimal(),
        maxInstrumentExposurePct = maxInstrumentExposurePct.toBigDecimal(),
        maxPortfolioExposurePct = maxPortfolioExposurePct.toBigDecimal(),
        maxDailyLossPct = maxDailyLossPct.toBigDecimal(), maxDrawdownPct = maxDrawdownPct.toBigDecimal(),
        maxDataAgeMillis = maxDataAgeMillis, maxPriceDeviationBps = maxPriceDeviationBps.toBigDecimal(),
        maxOrdersPerWindow = maxOrdersPerWindow, orderWindowMillis = orderWindowMillis,
        profitTargetPct = profitTargetPct?.toBigDecimal(), profitTargetNetOfCosts = profitTargetNetOfCosts
    )

    companion object {
        fun fromDomain(profile: RiskProfile, recordedAtEpochMillis: Long) = RiskProfileEntity(
            profileId = profile.profileId, version = profile.version, status = profile.status.name,
            portfolioId = profile.portfolioId, strategyId = profile.strategyId, baseCurrency = profile.baseCurrency,
            maxRiskPerTradePct = profile.maxRiskPerTradePct.toPlainString(),
            maxOrderExposurePct = profile.maxOrderExposurePct.toPlainString(),
            maxInstrumentExposurePct = profile.maxInstrumentExposurePct.toPlainString(),
            maxPortfolioExposurePct = profile.maxPortfolioExposurePct.toPlainString(),
            maxDailyLossPct = profile.maxDailyLossPct.toPlainString(),
            maxDrawdownPct = profile.maxDrawdownPct.toPlainString(),
            maxDataAgeMillis = profile.maxDataAgeMillis,
            maxPriceDeviationBps = profile.maxPriceDeviationBps.toPlainString(),
            maxOrdersPerWindow = profile.maxOrdersPerWindow, orderWindowMillis = profile.orderWindowMillis,
            profitTargetPct = profile.profitTargetPct?.toPlainString(),
            profitTargetNetOfCosts = profile.profitTargetNetOfCosts,
            recordedAtEpochMillis = recordedAtEpochMillis
        )
    }
}

@Dao
interface RiskProfileDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(profile: RiskProfileEntity)

    @Query("SELECT MAX(version) FROM risk_profiles WHERE profileId = :profileId")
    suspend fun latestVersion(profileId: String): Int?

    @Query("SELECT * FROM risk_profiles WHERE profileId = :profileId ORDER BY version")
    suspend fun versions(profileId: String): List<RiskProfileEntity>

    /** The latest version of every profile of a portfolio, whatever its status. */
    @Query("""
        SELECT * FROM risk_profiles latest
        WHERE latest.portfolioId = :portfolioId
          AND NOT EXISTS (
              SELECT 1 FROM risk_profiles newer
              WHERE newer.profileId = latest.profileId AND newer.version > latest.version
          )
        ORDER BY latest.profileId
    """)
    suspend fun currentVersions(portfolioId: String): List<RiskProfileEntity>

    /** The version of every profile of a portfolio in force at [atEpochMillis]: the latest one recorded by then. */
    @Query("""
        SELECT * FROM risk_profiles latest
        WHERE latest.portfolioId = :portfolioId AND latest.recordedAtEpochMillis <= :atEpochMillis
          AND NOT EXISTS (
              SELECT 1 FROM risk_profiles newer
              WHERE newer.profileId = latest.profileId AND newer.version > latest.version
                AND newer.recordedAtEpochMillis <= :atEpochMillis
          )
        ORDER BY latest.profileId
    """)
    suspend fun versionsAsOf(portfolioId: String, atEpochMillis: Long): List<RiskProfileEntity>

    /** Appends the next version; the version passed in is ignored and assigned here, inside the transaction. */
    @Transaction
    suspend fun appendVersion(profile: RiskProfileEntity): RiskProfileEntity {
        val next = profile.copy(version = (latestVersion(profile.profileId) ?: 0) + 1)
        insert(next)
        return next
    }
}

/** #286: the risk-profile table, append-only. */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS risk_profiles (
                profileId TEXT NOT NULL, version INTEGER NOT NULL, status TEXT NOT NULL, portfolioId TEXT NOT NULL,
                strategyId TEXT, baseCurrency TEXT NOT NULL, maxRiskPerTradePct TEXT NOT NULL,
                maxOrderExposurePct TEXT NOT NULL, maxInstrumentExposurePct TEXT NOT NULL,
                maxPortfolioExposurePct TEXT NOT NULL, maxDailyLossPct TEXT NOT NULL, maxDrawdownPct TEXT NOT NULL,
                maxDataAgeMillis INTEGER NOT NULL, maxPriceDeviationBps TEXT NOT NULL, maxOrdersPerWindow INTEGER NOT NULL,
                orderWindowMillis INTEGER NOT NULL, profitTargetPct TEXT, profitTargetNetOfCosts INTEGER NOT NULL,
                recordedAtEpochMillis INTEGER NOT NULL,
                PRIMARY KEY(profileId, version),
                FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE NO ACTION
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_risk_profiles_portfolioId ON risk_profiles(portfolioId)")
    }
}

/**
 * Persistence of risk profiles and their resolution into the snapshot the pre-trade evaluator needs, with the shipped
 * global policy ([AportIqRiskPolicy]) attached. Only the latest version of each profile counts: a disabled latest
 * version blocks instead of falling back to an older active one (fail closed).
 */
class RiskProfileRepository(private val dao: RiskProfileDao) {
    /** Validates an ACTIVE profile against the global ceilings and stores it as the next version. */
    suspend fun save(profile: RiskProfile, recordedAtEpochMillis: Long): RiskProfile {
        require(recordedAtEpochMillis >= 0L) { "Recording timestamp cannot be negative" }
        if (profile.status == RiskProfileStatus.ACTIVE) {
            RiskProfileValidator.validate(profile.copy(version = 1), AportIqRiskPolicy.guardrails)
        }
        return dao.appendVersion(RiskProfileEntity.fromDomain(profile, recordedAtEpochMillis)).toDomain()
    }

    suspend fun versions(profileId: String): List<RiskProfile> = dao.versions(profileId).map { it.toDomain() }

    /** The current portfolio profile (latest version, any status), for the form. */
    suspend fun currentPortfolioProfile(portfolioId: String): RiskProfile? =
        dao.currentVersions(portfolioId).map { it.toDomain() }.singleOrNull { it.strategyId == null }

    /**
     * The profile in force at the evaluation instant, never one recorded later. Disabled versions take part in the
     * resolution, so a disabled strategy profile rejects instead of letting the portfolio profile apply. Throws when
     * no single active profile applies: the caller turns that into a rejection, never a default.
     */
    suspend fun snapshotFor(
        portfolioId: String,
        strategyId: String?,
        evaluatedAtEpochMillis: Long
    ): RiskProfileSnapshot {
        val inForce = dao.versionsAsOf(portfolioId, evaluatedAtEpochMillis).map { it.toDomain() }
        val resolved = RiskProfileResolver.resolve(
            portfolioId, strategyId, inForce, AportIqRiskPolicy.guardrails, evaluatedAtEpochMillis
        )
        return AportIqRiskPolicy.snapshot(resolved.profile, evaluatedAtEpochMillis)
    }
}
