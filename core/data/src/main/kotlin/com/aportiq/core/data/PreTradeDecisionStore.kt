package com.aportiq.core.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aportiq.core.domain.DecisionBasis
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.ProposalOrigin
import java.math.BigDecimal

/** One stored pre-trade decision (#294), append-only; the sequence orders decisions with equal timestamps. */
@Entity(
    tableName = "pre_trade_decisions",
    foreignKeys = [
        ForeignKey(
            entity = PaperOrderProposalEntity::class, parentColumns = ["id"], childColumns = ["proposalId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [Index("proposalId")]
)
data class PreTradeDecisionEntity(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    val proposalId: String,
    val proposalPayloadDigest: String,
    val origin: String,
    val status: String,
    /** Rejection reason names, comma-separated, in the evaluator's order; empty for an approval. */
    val reasons: String,
    val profileId: String?,
    val profileVersion: Int?,
    val policyVersion: String,
    val evaluatedAtEpochMillis: Long,
    /** The quote and costs the decision rested on (#246); all null for a decision without basis. */
    val basisBidPrice: String? = null,
    val basisAskPrice: String? = null,
    val basisQuoteObservedAtEpochMillis: Long? = null,
    val basisQuoteSource: String? = null,
    val basisMaxDeviationBps: String? = null,
    val basisCostsMaxQuoteAgeMillis: Long? = null,
    val basisCostsSlippageBps: String? = null,
    val basisCostsFixedFee: String? = null,
    val basisCostsFeeRate: String? = null
) {
    fun toDomain() = PreTradeDecisionRecord(
        proposalId = proposalId,
        proposalPayloadDigest = proposalPayloadDigest,
        origin = ProposalOrigin.valueOf(origin),
        status = PreTradeDecisionStatus.valueOf(status),
        reasons = reasons.split(',').filter { it.isNotEmpty() }.map { PreTradeRejectionReason.valueOf(it) },
        profileId = profileId,
        profileVersion = profileVersion,
        policyVersion = policyVersion,
        evaluatedAtEpochMillis = evaluatedAtEpochMillis,
        basis = basisOrNull()
    )

    private fun basisOrNull(): DecisionBasis? {
        if (basisBidPrice == null) return null
        return DecisionBasis(
            bidPrice = BigDecimal(basisBidPrice),
            askPrice = BigDecimal(requireNotNull(basisAskPrice)),
            quoteObservedAtEpochMillis = requireNotNull(basisQuoteObservedAtEpochMillis),
            quoteSourceId = requireNotNull(basisQuoteSource),
            maxPriceDeviationBps = BigDecimal(requireNotNull(basisMaxDeviationBps)),
            costs = PaperExecutionPolicy(
                maxQuoteAgeMillis = requireNotNull(basisCostsMaxQuoteAgeMillis),
                slippageBps = BigDecimal(requireNotNull(basisCostsSlippageBps)),
                fixedFee = BigDecimal(requireNotNull(basisCostsFixedFee)),
                proportionalFeeRate = BigDecimal(requireNotNull(basisCostsFeeRate))
            )
        )
    }

    companion object {
        fun fromDomain(record: PreTradeDecisionRecord) = PreTradeDecisionEntity(
            proposalId = record.proposalId,
            proposalPayloadDigest = record.proposalPayloadDigest,
            origin = record.origin.name,
            status = record.status.name,
            reasons = record.reasons.joinToString(",") { it.name },
            profileId = record.profileId,
            profileVersion = record.profileVersion,
            policyVersion = record.policyVersion,
            evaluatedAtEpochMillis = record.evaluatedAtEpochMillis,
            basisBidPrice = record.basis?.bidPrice?.toPlainString(),
            basisAskPrice = record.basis?.askPrice?.toPlainString(),
            basisQuoteObservedAtEpochMillis = record.basis?.quoteObservedAtEpochMillis,
            basisQuoteSource = record.basis?.quoteSourceId,
            basisMaxDeviationBps = record.basis?.maxPriceDeviationBps?.toPlainString(),
            basisCostsMaxQuoteAgeMillis = record.basis?.costs?.maxQuoteAgeMillis,
            basisCostsSlippageBps = record.basis?.costs?.slippageBps?.toPlainString(),
            basisCostsFixedFee = record.basis?.costs?.fixedFee?.toPlainString(),
            basisCostsFeeRate = record.basis?.costs?.proportionalFeeRate?.toPlainString()
        )
    }
}

@Dao
interface PreTradeDecisionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(decision: PreTradeDecisionEntity)

    @Query("SELECT * FROM pre_trade_decisions WHERE proposalId = :proposalId ORDER BY sequence DESC LIMIT 1")
    suspend fun latestFor(proposalId: String): PreTradeDecisionEntity?

    @Query("SELECT * FROM pre_trade_decisions WHERE proposalId = :proposalId ORDER BY sequence")
    suspend fun historyFor(proposalId: String): List<PreTradeDecisionEntity>
}

/** #294: the pre-trade decision log. */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pre_trade_decisions (
                sequence INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, proposalId TEXT NOT NULL,
                proposalPayloadDigest TEXT NOT NULL, origin TEXT NOT NULL, status TEXT NOT NULL, reasons TEXT NOT NULL,
                profileId TEXT, profileVersion INTEGER, policyVersion TEXT NOT NULL,
                evaluatedAtEpochMillis INTEGER NOT NULL,
                FOREIGN KEY(proposalId) REFERENCES paper_order_proposals(id) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_pre_trade_decisions_proposalId ON pre_trade_decisions(proposalId)")
    }
}

/** #246: the quote and cost policy a decision rested on; earlier decisions keep none and cannot send orders. */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "basisBidPrice TEXT", "basisAskPrice TEXT", "basisQuoteObservedAtEpochMillis INTEGER",
            "basisQuoteSource TEXT", "basisMaxDeviationBps TEXT", "basisCostsMaxQuoteAgeMillis INTEGER",
            "basisCostsSlippageBps TEXT", "basisCostsFixedFee TEXT", "basisCostsFeeRate TEXT"
        ).forEach { db.execSQL("ALTER TABLE pre_trade_decisions ADD COLUMN $it") }
    }
}

/** Stores every pre-trade decision; the approval of a proposal reads the latest one ([PaperTradingRepository]). */
class PreTradeDecisionRepository(private val dao: PreTradeDecisionDao) {
    suspend fun record(decision: PreTradeDecisionRecord) = dao.insert(PreTradeDecisionEntity.fromDomain(decision))

    suspend fun latestFor(proposalId: String): PreTradeDecisionRecord? = dao.latestFor(proposalId)?.toDomain()

    suspend fun historyFor(proposalId: String): List<PreTradeDecisionRecord> =
        dao.historyFor(proposalId).map { it.toDomain() }
}
