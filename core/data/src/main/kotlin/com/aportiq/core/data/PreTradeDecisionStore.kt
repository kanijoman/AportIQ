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
import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeRejectionReason
import com.aportiq.core.domain.ProposalOrigin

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
    val evaluatedAtEpochMillis: Long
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
        evaluatedAtEpochMillis = evaluatedAtEpochMillis
    )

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
            evaluatedAtEpochMillis = record.evaluatedAtEpochMillis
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

/** Stores every pre-trade decision; the approval of a proposal reads the latest one ([PaperTradingRepository]). */
class PreTradeDecisionRepository(private val dao: PreTradeDecisionDao) {
    suspend fun record(decision: PreTradeDecisionRecord) = dao.insert(PreTradeDecisionEntity.fromDomain(decision))

    suspend fun latestFor(proposalId: String): PreTradeDecisionRecord? = dao.latestFor(proposalId)?.toDomain()

    suspend fun historyFor(proposalId: String): List<PreTradeDecisionRecord> =
        dao.historyFor(proposalId).map { it.toDomain() }
}
