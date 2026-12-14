package com.aportiq.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.ForeignKey
import androidx.room.Transaction
import androidx.room.OnConflictStrategy
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import com.aportiq.core.domain.InstrumentReferenceValidator
import com.aportiq.core.domain.AssetClass
import com.aportiq.core.domain.ClassificationVerificationMethod
import com.aportiq.core.domain.VerifiedAssetClassification
import com.aportiq.core.domain.VerifiedAssetClassificationValidator
import java.math.BigDecimal
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "portfolios", indices = [Index("name")])
data class PortfolioEntity(
    @PrimaryKey val id: String,
    val name: String,
    val baseCurrency: String,
    val createdAtEpochMillis: Long
)

@Entity(tableName = "portfolio_broker_accounts", primaryKeys = ["portfolioId", "brokerAccountId"],
    foreignKeys = [
        ForeignKey(entity = PortfolioEntity::class, parentColumns = ["id"], childColumns = ["portfolioId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = BrokerAccountEntity::class, parentColumns = ["id"], childColumns = ["brokerAccountId"], onDelete = ForeignKey.CASCADE)
    ], indices = [Index("brokerAccountId")])
data class PortfolioBrokerAccountCrossRef(val portfolioId: String, val brokerAccountId: String)

@Entity(tableName = "instruments", indices = [Index("symbol")])
data class InstrumentEntity(
    @PrimaryKey val id: String,
    val symbol: String,
    val name: String,
    val currency: String,
    val assetType: String
)

@Entity(
    tableName = "instrument_asset_classifications",
    foreignKeys = [
        ForeignKey(entity = InstrumentEntity::class, parentColumns = ["id"], childColumns = ["instrumentId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [
        Index("instrumentId"),
        Index(value = ["instrumentId", "verifiedAtEpochMillis", "validFromEpochMillis"])
    ]
)
data class AssetClassificationEntity(
    @PrimaryKey val id: String,
    val instrumentId: String,
    val assetClass: String,
    val taxonomyVersion: String,
    val sourceId: String,
    val verifiedAtEpochMillis: Long,
    val verificationMethod: String,
    val evidenceReference: String?,
    val validFromEpochMillis: Long,
    val validToEpochMillis: Long?
) {
    fun toDomain() = VerifiedAssetClassification(
        instrumentId = instrumentId,
        assetClass = AssetClass.valueOf(assetClass),
        taxonomyVersion = taxonomyVersion,
        sourceId = sourceId,
        verifiedAtEpochMillis = verifiedAtEpochMillis,
        verificationMethod = ClassificationVerificationMethod.valueOf(verificationMethod),
        evidenceReference = evidenceReference,
        validFromEpochMillis = validFromEpochMillis,
        validToEpochMillis = validToEpochMillis
    )

    companion object {
        fun fromDomain(id: String, value: VerifiedAssetClassification) = AssetClassificationEntity(
            id = id,
            instrumentId = value.instrumentId,
            assetClass = value.assetClass.name,
            taxonomyVersion = value.taxonomyVersion,
            sourceId = value.sourceId,
            verifiedAtEpochMillis = value.verifiedAtEpochMillis,
            verificationMethod = value.verificationMethod.name,
            evidenceReference = value.evidenceReference,
            validFromEpochMillis = value.validFromEpochMillis,
            validToEpochMillis = value.validToEpochMillis
        )
    }
}

@Entity(
    tableName = "listings",
    foreignKeys = [
        ForeignKey(entity = InstrumentEntity::class, parentColumns = ["id"], childColumns = ["instrumentId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("instrumentId"), Index(value = ["mic", "localSymbol", "tradingCurrency"])]
)
data class ListingEntity(
    @PrimaryKey val id: String,
    val instrumentId: String,
    val mic: String,
    val localSymbol: String,
    val tradingCurrency: String,
    val timezone: String,
    val calendarId: String,
    val status: String,
    val validFromEpochMillis: Long? = null,
    val validToEpochMillis: Long? = null
)

@Entity(
    tableName = "provider_instrument_mappings",
    foreignKeys = [
        ForeignKey(entity = ListingEntity::class, parentColumns = ["id"], childColumns = ["listingId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("listingId"), Index("providerId")]
)
data class ProviderInstrumentMappingEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val listingId: String,
    val providerSymbol: String,
    val providerExchange: String? = null,
    val validFromEpochMillis: Long? = null,
    val validToEpochMillis: Long? = null,
    val verifiedAtEpochMillis: Long? = null,
    val verificationMethod: String = "",
    val status: String
)

@Entity(
    tableName = "ledger_events",
    foreignKeys = [
        ForeignKey(entity = PortfolioEntity::class, parentColumns = ["id"], childColumns = ["portfolioId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = InstrumentEntity::class, parentColumns = ["id"], childColumns = ["instrumentId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = ListingEntity::class, parentColumns = ["id"], childColumns = ["listingId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(
            entity = PortfolioBrokerAccountCrossRef::class,
            parentColumns = ["portfolioId", "brokerAccountId"],
            childColumns = ["portfolioId", "brokerAccountId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index("portfolioId"), Index("instrumentId"),
        Index(value = ["portfolioId", "occurredAtEpochMillis"]),
        Index(value = ["portfolioId", "brokerAccountId", "occurredAtEpochMillis"]),
        Index("transferId"), Index("listingId")
    ]
)
data class LedgerEventEntity(
    @PrimaryKey val id: String,
    val portfolioId: String,
    val instrumentId: String?,
    val type: String,
    val currency: String,
    val quantity: String,
    val unitPrice: String,
    val fee: String,
    val cashAmount: String,
    val occurredAtEpochMillis: Long,
    val reversesEventId: String? = null,
    val brokerAccountId: String? = null,
    val accountAttribution: String = "ACCOUNT",
    val transferId: String? = null,
    val reversesTransferId: String? = null,
    val listingId: String? = null
)

@Entity(
    tableName = "portfolio_valuation_snapshots",
    foreignKeys = [
        ForeignKey(entity = PortfolioEntity::class, parentColumns = ["id"], childColumns = ["portfolioId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index(value = ["portfolioId", "valuationDateUtc"], unique = true)]
)
data class PortfolioValuationSnapshotEntity(
    @PrimaryKey val id: String,
    val portfolioId: String,
    val valuationDateUtc: String,
    val valuationAtEpochMillis: Long,
    val capturedAtEpochMillis: Long,
    val baseCurrency: String,
    val totalEquityBase: String,
    val marketValueBase: String,
    val cashValueBase: String,
    val externalFlowsBase: String,
    val fxSelectionPolicyVersion: String,
    val provenanceDigest: String,
    val maxDataAgeMillis: Long,
    /** Versioned lossless payload with all positions, RAW prices and FX observations used. */
    val performancePayload: String
) {
    fun toCompleteDomain() = com.aportiq.core.domain.CompletePortfolioValuationSnapshot(
        metadata = toDomain(),
        performance = PortfolioPerformanceSnapshotCodec.decode(performancePayload)
    )

    fun toDomain() = com.aportiq.core.domain.PortfolioValuationSnapshot(
        portfolioId, valuationDateUtc, valuationAtEpochMillis, capturedAtEpochMillis,
        baseCurrency, BigDecimal(totalEquityBase), BigDecimal(marketValueBase),
        BigDecimal(cashValueBase), BigDecimal(externalFlowsBase),
        fxSelectionPolicyVersion, provenanceDigest, maxDataAgeMillis
    )
}

@Entity(
    tableName = "paper_trading_state",
    foreignKeys = [ForeignKey(entity = PortfolioEntity::class, parentColumns = ["id"], childColumns = ["portfolioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("portfolioId")]
)
data class PaperTradingStateEntity(
    @PrimaryKey val accountId: String,
    val portfolioId: String,
    val schemaVersion: Int,
    val statePayload: String,
    val updatedAtEpochMillis: Long
)

@Entity(
    tableName = "paper_order_proposals",
    foreignKeys = [ForeignKey(entity = PortfolioEntity::class, parentColumns = ["id"], childColumns = ["portfolioId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("portfolioId"), Index("status")]
)
data class PaperOrderProposalEntity(
    @PrimaryKey val id: String,
    val portfolioId: String,
    val brokerAccountId: String,
    val instrumentId: String,
    val listingId: String,
    val requestPayload: String,
    val status: String,
    val createdAtEpochMillis: Long,
    val decidedAtEpochMillis: Long? = null,
    val decidedBy: String? = null,
    val decisionNote: String? = null
)

@Entity(
    tableName = "paper_order_records",
    foreignKeys = [ForeignKey(entity = PaperOrderProposalEntity::class, parentColumns = ["id"], childColumns = ["proposalId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index(value = ["brokerAccountId", "clientOrderId"], unique = true), Index("portfolioId"), Index("proposalId")]
)
data class PaperOrderRecordEntity(
    @PrimaryKey val id: String,
    val proposalId: String,
    val portfolioId: String,
    val brokerAccountId: String,
    val clientOrderId: String,
    val orderPayload: String,
    val status: String,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long
)

@Entity(
    tableName = "paper_execution_records",
    foreignKeys = [ForeignKey(entity = PaperOrderRecordEntity::class, parentColumns = ["id"], childColumns = ["orderId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("orderId"), Index("portfolioId"), Index(value = ["ledgerEventId"], unique = true)]
)
data class PaperExecutionRecordEntity(
    @PrimaryKey val executionId: String,
    val orderId: String,
    val portfolioId: String,
    val brokerAccountId: String,
    val instrumentId: String,
    val listingId: String,
    val side: String,
    val quantity: String,
    val price: String,
    val fee: String,
    val currency: String,
    val executedAtEpochMillis: Long,
    val ledgerEventId: String
)

@Entity(
    tableName = "execution_audit_events",
    foreignKeys = [ForeignKey(entity = PortfolioEntity::class, parentColumns = ["id"], childColumns = ["portfolioId"], onDelete = ForeignKey.RESTRICT)],
    indices = [
        Index(value = ["portfolioId", "sequenceNumber"], unique = true),
        Index("correlationId"), Index("proposalId"), Index("orderId"),
        Index("executionId"), Index("occurredAtEpochMillis")
    ]
)
data class ExecutionAuditEventEntity(
    @PrimaryKey val eventId: String,
    val sequenceNumber: Long,
    val correlationId: String,
    val portfolioId: String,
    val brokerAccountId: String?,
    val proposalId: String?,
    val orderId: String?,
    val executionId: String?,
    val eventType: String,
    val outcome: String,
    val occurredAtEpochMillis: Long,
    /** Pipe-separated stable reason codes; the domain validator excludes the delimiter. */
    val reasonCodes: String,
    val riskProfileId: String?,
    val riskProfileVersion: Int?,
    val sourceId: String?
)

@Dao
interface PortfolioValuationSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertValidated(snapshot: PortfolioValuationSnapshotEntity)

    @Query("SELECT * FROM portfolio_valuation_snapshots WHERE portfolioId = :portfolioId ORDER BY valuationDateUtc ASC")
    suspend fun getHistory(portfolioId: String): List<PortfolioValuationSnapshotEntity>

    @Query("SELECT * FROM portfolio_valuation_snapshots WHERE portfolioId = :portfolioId AND valuationDateUtc = :dateUtc LIMIT 1")
    suspend fun getForDate(portfolioId: String, dateUtc: String): PortfolioValuationSnapshotEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM portfolios WHERE id = :portfolioId)")
    suspend fun portfolioExists(portfolioId: String): Boolean

    @Transaction
    suspend fun saveCompleteSnapshot(snapshot: PortfolioValuationSnapshotEntity) {
        com.aportiq.core.domain.PortfolioValuationSnapshotValidator.validate(snapshot.toDomain())
        require(portfolioExists(snapshot.portfolioId)) { "Unknown portfolio: ${snapshot.portfolioId}" }
        com.aportiq.core.domain.CompletePortfolioValuationSnapshotValidator.validate(
            snapshot.toCompleteDomain()
        )
        insertValidated(snapshot)
    }
}

@Dao
interface PortfolioDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertExecutionAuditEvent(event: ExecutionAuditEventEntity)

    @Query("SELECT * FROM execution_audit_events WHERE eventId = :eventId LIMIT 1")
    suspend fun getExecutionAuditEvent(eventId: String): ExecutionAuditEventEntity?

    @Query("SELECT MAX(sequenceNumber) FROM execution_audit_events WHERE portfolioId = :portfolioId")
    suspend fun latestExecutionAuditSequence(portfolioId: String): Long?

    @Query("SELECT * FROM execution_audit_events WHERE portfolioId = :portfolioId ORDER BY sequenceNumber ASC")
    suspend fun getExecutionAuditEventsForPortfolio(portfolioId: String): List<ExecutionAuditEventEntity>

    @Query("SELECT * FROM execution_audit_events WHERE correlationId = :correlationId ORDER BY occurredAtEpochMillis ASC, sequenceNumber ASC")
    suspend fun getExecutionAuditEventsForCorrelation(correlationId: String): List<ExecutionAuditEventEntity>

    @Transaction
    suspend fun appendExecutionAuditEvent(event: ExecutionAuditEventEntity): Boolean {
        val existing = getExecutionAuditEvent(event.eventId)
        if (existing != null) {
            require(existing == event) { "Audit event ID was reused with different content" }
            return false
        }
        val expectedSequence = (latestExecutionAuditSequence(event.portfolioId) ?: 0L) + 1L
        require(event.sequenceNumber == expectedSequence) {
            "Audit sequence must be contiguous within its portfolio"
        }
        insertExecutionAuditEvent(event)
        return true
    }

    /** #214: the sequence is read and used in the same transaction, so a concurrent writer cannot reuse it. */
    @Transaction
    suspend fun appendNextExecutionAuditEvent(event: ExecutionAuditEventEntity): ExecutionAuditEventEntity {
        val sequenced = event.copy(sequenceNumber = (latestExecutionAuditSequence(event.portfolioId) ?: 0L) + 1L)
        appendExecutionAuditEvent(sequenced)
        return sequenced
    }


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePaperTradingState(state: PaperTradingStateEntity)

    @Query("SELECT * FROM paper_trading_state WHERE accountId = :accountId LIMIT 1")
    suspend fun getPaperTradingState(accountId: String): PaperTradingStateEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPaperProposal(proposal: PaperOrderProposalEntity)

    @Query("SELECT * FROM paper_order_proposals WHERE id = :id LIMIT 1")
    suspend fun getPaperProposal(id: String): PaperOrderProposalEntity?

    @Query("SELECT * FROM paper_order_proposals WHERE portfolioId = :portfolioId ORDER BY createdAtEpochMillis DESC, id")
    suspend fun getPaperProposalsForPortfolio(portfolioId: String): List<PaperOrderProposalEntity>

    @Query("UPDATE paper_order_proposals SET status = :status, decidedAtEpochMillis = :decidedAt, decidedBy = :decidedBy, decisionNote = :note WHERE id = :id AND status = 'PENDING'")
    suspend fun decidePaperProposal(id: String, status: String, decidedAt: Long, decidedBy: String, note: String?): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPaperOrder(order: PaperOrderRecordEntity)

    @Query("SELECT * FROM paper_order_records WHERE id = :id LIMIT 1")
    suspend fun getPaperOrder(id: String): PaperOrderRecordEntity?

    @Query("SELECT * FROM paper_order_records WHERE portfolioId = :portfolioId ORDER BY createdAtEpochMillis DESC, id")
    suspend fun getPaperOrdersForPortfolio(portfolioId: String): List<PaperOrderRecordEntity>

    @Query("SELECT * FROM paper_order_records WHERE proposalId = :proposalId LIMIT 1")
    suspend fun getPaperOrderForProposal(proposalId: String): PaperOrderRecordEntity?

    @Query("UPDATE paper_order_records SET orderPayload = :payload, status = :status, updatedAtEpochMillis = :updatedAt WHERE id = :id")
    suspend fun updatePaperOrder(id: String, payload: String, status: String, updatedAt: Long)

    @Query("SELECT * FROM paper_execution_records WHERE executionId = :executionId LIMIT 1")
    suspend fun getPaperExecution(executionId: String): PaperExecutionRecordEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPaperExecution(execution: PaperExecutionRecordEntity)

    @Query("SELECT * FROM paper_execution_records WHERE orderId = :orderId ORDER BY executedAtEpochMillis, executionId")
    suspend fun getPaperExecutionsForOrder(orderId: String): List<PaperExecutionRecordEntity>

    @Query("SELECT * FROM paper_execution_records WHERE portfolioId = :portfolioId ORDER BY executedAtEpochMillis DESC, executionId")
    suspend fun getPaperExecutionsForPortfolio(portfolioId: String): List<PaperExecutionRecordEntity>

    @Transaction
    suspend fun appendPaperExecutionAndLedger(
        execution: PaperExecutionRecordEntity,
        ledgerEvent: LedgerEventEntity
    ): Boolean {
        require(execution.executionId.isNotBlank()) { "Execution ID is required" }
        require(execution.ledgerEventId == ledgerEvent.id) { "Execution and ledger event IDs must match" }
        val existing = getPaperExecution(execution.executionId)
        if (existing != null) {
            require(existing == execution) { "Execution ID was reused with different economic data" }
            return false
        }
        val order = getPaperOrder(execution.orderId)
            ?: throw IllegalArgumentException("Unknown paper order")
        val proposal = getPaperProposal(order.proposalId)
            ?: throw IllegalArgumentException("Unknown paper order proposal")
        require(proposal.status == "APPROVED" && !proposal.decidedBy.isNullOrBlank()) {
            "A human-approved proposal is required before recording a paper fill"
        }
        require(order.portfolioId == execution.portfolioId &&
            order.brokerAccountId == execution.brokerAccountId &&
            proposal.portfolioId == execution.portfolioId &&
            proposal.brokerAccountId == execution.brokerAccountId &&
            proposal.instrumentId == execution.instrumentId &&
            proposal.listingId == execution.listingId
        ) { "Execution attribution does not match the approved proposal" }
        require(ledgerEvent.portfolioId == execution.portfolioId &&
            ledgerEvent.brokerAccountId == execution.brokerAccountId &&
            ledgerEvent.instrumentId == execution.instrumentId &&
            ledgerEvent.listingId == execution.listingId
        ) { "Ledger attribution does not match the execution" }
        appendValidatedLedgerEvent(ledgerEvent)
        insertPaperExecution(execution)
        return true
    }
    @Insert suspend fun insertPortfolio(portfolio: PortfolioEntity)
    @Query("SELECT * FROM portfolios ORDER BY id") suspend fun getAllPortfolios(): List<PortfolioEntity>
    @Query("SELECT * FROM portfolios ORDER BY createdAtEpochMillis DESC, id") fun observePortfolios(): Flow<List<PortfolioEntity>>
    @Query("SELECT * FROM portfolios WHERE id = :id LIMIT 1") suspend fun getPortfolio(id: String): PortfolioEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertBrokerAccount(account: BrokerAccountEntity)
    @Query("SELECT * FROM broker_accounts WHERE id = :id LIMIT 1")
    suspend fun getBrokerAccount(id: String): BrokerAccountEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun linkBrokerAccount(link: PortfolioBrokerAccountCrossRef)
    @Transaction
    suspend fun ensureManualBrokerAccount(portfolioId: String): String {
        require(getPortfolio(portfolioId) != null) { "Unknown portfolio: $portfolioId" }
        val accountId = "manual-$portfolioId"
        insertBrokerAccount(BrokerAccountEntity(accountId, "MANUAL", "Manual"))
        linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolioId, accountId))
        return accountId
    }

    @Transaction
    suspend fun createBrokerAccountForPortfolio(portfolioId: String, account: BrokerAccountEntity) {
        require(getPortfolio(portfolioId) != null) { "Unknown portfolio: $portfolioId" }
        require(account.id.isNotBlank() && account.displayName.isNotBlank()) { "Account ID and display name are required" }
        insertBrokerAccount(account)
        require(!isBrokerAccountLinked(portfolioId, account.id)) { "Broker account is already linked to this portfolio" }
        linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolioId, account.id))
        require(isBrokerAccountLinked(portfolioId, account.id)) { "Could not link broker account to portfolio" }
    }
    @Query("SELECT EXISTS(SELECT 1 FROM portfolio_broker_accounts WHERE portfolioId = :portfolioId AND brokerAccountId = :accountId)")
    suspend fun isBrokerAccountLinked(portfolioId: String, accountId: String): Boolean
    @Query("SELECT portfolioId FROM portfolio_broker_accounts WHERE brokerAccountId = :accountId ORDER BY portfolioId")
    suspend fun getPortfolioIdsForBrokerAccount(accountId: String): List<String>
    @Insert suspend fun insertInstrument(instrument: InstrumentEntity)
    @Query("SELECT * FROM instruments WHERE symbol = :symbol AND currency = :currency LIMIT 1") suspend fun findInstrument(symbol: String, currency: String): InstrumentEntity?
    @Query("SELECT * FROM instruments WHERE id = :id LIMIT 1") suspend fun getInstrument(id: String): InstrumentEntity?
    @Query("SELECT * FROM instruments ORDER BY name, id") suspend fun getInstruments(): List<InstrumentEntity>
    @Insert suspend fun insertAssetClassification(classification: AssetClassificationEntity)
    @Query("SELECT * FROM instrument_asset_classifications WHERE instrumentId = :instrumentId ORDER BY verifiedAtEpochMillis DESC, validFromEpochMillis DESC, id")
    suspend fun getAssetClassificationsForInstrument(instrumentId: String): List<AssetClassificationEntity>
    @Transaction
    suspend fun insertVerifiedAssetClassification(classification: AssetClassificationEntity) {
        require(getInstrument(classification.instrumentId) != null) {
            "Unknown instrument: ${classification.instrumentId}"
        }
        val candidate = classification.toDomain()
        VerifiedAssetClassificationValidator.validate(candidate)
        val existing = getAssetClassificationsForInstrument(classification.instrumentId).map { it.toDomain() }
        val sameKnowledgeOverlaps = existing.filter { previous ->
            previous.verifiedAtEpochMillis == candidate.verifiedAtEpochMillis &&
                previous.validFromEpochMillis < (candidate.validToEpochMillis ?: Long.MAX_VALUE) &&
                candidate.validFromEpochMillis < (previous.validToEpochMillis ?: Long.MAX_VALUE)
        }
        require(sameKnowledgeOverlaps.none { it.assetClass != candidate.assetClass }) {
            "Conflicting asset classifications overlap at the same knowledge timestamp"
        }
        require(existing.none { it == candidate }) { "Identical asset classification already exists" }
        insertAssetClassification(classification)
    }
    @Insert suspend fun insertListing(listing: ListingEntity)
    @Query("SELECT * FROM listings WHERE id = :id LIMIT 1") suspend fun getListing(id: String): ListingEntity?
    @Query("SELECT * FROM listings WHERE instrumentId = :instrumentId ORDER BY mic, localSymbol, tradingCurrency, id")
    suspend fun getListingsForInstrument(instrumentId: String): List<ListingEntity>
    @Insert suspend fun insertProviderMapping(mapping: ProviderInstrumentMappingEntity)
    @Query("SELECT * FROM provider_instrument_mappings WHERE listingId = :listingId ORDER BY providerId, id")
    suspend fun getProviderMappingsForListing(listingId: String): List<ProviderInstrumentMappingEntity>

    @Transaction
    suspend fun insertInstrumentWithListing(instrument: InstrumentEntity, listing: ListingEntity) {
        require(instrument.id.isNotBlank() && instrument.name.isNotBlank()) { "Instrument identity and name are required" }
        require(listing.instrumentId == instrument.id) { "Listing must belong to the created instrument" }
        InstrumentReferenceValidator.validateListing(listing.toDomain())
        insertInstrument(instrument)
        insertListing(listing)
    }

    @Transaction
    suspend fun registerListing(listing: ListingEntity) {
        require(getInstrument(listing.instrumentId) != null) { "Unknown instrument: ${listing.instrumentId}" }
        InstrumentReferenceValidator.validateListing(listing.toDomain())
        insertListing(listing)
    }

    @Transaction
    suspend fun registerProviderMapping(mapping: ProviderInstrumentMappingEntity) {
        require(getListing(mapping.listingId) != null) { "Unknown listing: ${mapping.listingId}" }
        InstrumentReferenceValidator.validateProviderMapping(mapping.toDomain())
        insertProviderMapping(mapping)
    }

    @Insert suspend fun insertLedgerEvent(event: LedgerEventEntity)
    @Query("SELECT * FROM ledger_events WHERE id = :id LIMIT 1") suspend fun getLedgerEvent(id: String): LedgerEventEntity?
    @Query("SELECT * FROM ledger_events WHERE reversesEventId = :eventId LIMIT 1") suspend fun getReversalFor(eventId: String): LedgerEventEntity?
    @Query("SELECT * FROM ledger_events WHERE portfolioId = :portfolioId ORDER BY occurredAtEpochMillis, rowid")
    suspend fun getLedgerEvents(portfolioId: String): List<LedgerEventEntity>

    @Query(
        "SELECT * FROM ledger_events WHERE portfolioId = :portfolioId AND (brokerAccountId IS NULL OR " +
            "brokerAccountId NOT IN (SELECT id FROM broker_accounts WHERE mode = 'PAPER')) " +
            "ORDER BY occurredAtEpochMillis, rowid"
    )
    suspend fun getRealLedgerEvents(portfolioId: String): List<LedgerEventEntity>

    /** Earliest event of any portfolio: the oldest date for which FX rates may be needed. */
    @Query("SELECT MIN(occurredAtEpochMillis) FROM ledger_events")
    suspend fun earliestLedgerEventAt(): Long?

    @Query("SELECT * FROM ledger_events WHERE portfolioId = :portfolioId AND brokerAccountId = :accountId AND accountAttribution = 'ACCOUNT' ORDER BY occurredAtEpochMillis, rowid")
    suspend fun getLedgerEventsForAccount(portfolioId: String, accountId: String): List<LedgerEventEntity>

    @Query("SELECT broker_accounts.* FROM broker_accounts INNER JOIN portfolio_broker_accounts ON broker_accounts.id = portfolio_broker_accounts.brokerAccountId WHERE portfolio_broker_accounts.portfolioId = :portfolioId ORDER BY broker_accounts.displayName, broker_accounts.id")
    suspend fun getBrokerAccountsForPortfolio(portfolioId: String): List<BrokerAccountEntity>

    /** Validates the complete portfolio ledger and appends one non-transfer event atomically. */
    @Transaction
    suspend fun appendValidatedLedgerEvent(event: LedgerEventEntity) {
        validateNewEvent(event, allowTransfer = false)
        event.reversesEventId?.let { targetId ->
            require(targetId.isNotBlank()) { "Reversal target ID is required" }
            val original = getLedgerEvent(targetId) ?: throw IllegalArgumentException("Unknown reversal target: $targetId")
            require(original.portfolioId == event.portfolioId) { "A reversal must belong to the original portfolio" }
            require(original.reversesEventId == null) { "A reversal cannot reverse another reversal" }
            require(original.type != LedgerType.TRANSFER_IN.name && original.type != LedgerType.TRANSFER_OUT.name) {
                "A transfer leg cannot be reversed individually"
            }
            require(getReversalFor(targetId) == null) { "Event $targetId has already been reversed" }
            require(event.occurredAtEpochMillis >= original.occurredAtEpochMillis) { "Reversal cannot predate its original event" }
            require(
                event.type == original.type && event.currency == original.currency &&
                    BigDecimal(event.cashAmount).compareTo(BigDecimal(original.cashAmount)) == 0 &&
                    event.instrumentId == original.instrumentId &&
                    event.listingId == original.listingId &&
                    BigDecimal(event.quantity).compareTo(BigDecimal(original.quantity)) == 0 &&
                    BigDecimal(event.unitPrice).compareTo(BigDecimal(original.unitPrice)) == 0 &&
                    BigDecimal(event.fee).compareTo(BigDecimal(original.fee)) == 0 &&
                    event.brokerAccountId == original.brokerAccountId &&
                    event.accountAttribution == original.accountAttribution
            ) { "A compensating event must preserve the original economic and attribution fields" }
        }
        val current = getLedgerEvents(event.portfolioId).map { it.toDomain() }
        LedgerProjector.projectDetailed(current + event.toDomain())
        insertLedgerEvent(event)
    }

    /** Inserts both transfer legs together; no single-leg transfer can be persisted. */
    @Transaction
    suspend fun appendValidatedTransfer(outgoing: LedgerEventEntity, incoming: LedgerEventEntity) {
        LedgerTransferPairValidator.validate(outgoing, incoming)
        validateNewEvent(outgoing, allowTransfer = true)
        validateNewEvent(incoming, allowTransfer = true)
        require(getLedgerEvent(outgoing.id) == null && getLedgerEvent(incoming.id) == null) {
            "Duplicate ledger event ID"
        }
        val current = getLedgerEvents(outgoing.portfolioId).map { it.toDomain() }
        LedgerProjector.projectDetailed(current + outgoing.toDomain() + incoming.toDomain())
        insertLedgerEvent(outgoing)
        insertLedgerEvent(incoming)
    }

    /** Appends the inverse transfer pair, linked to one existing transfer, atomically. */
    @Transaction
    suspend fun appendValidatedTransferCorrection(
        originalTransferId: String,
        outgoing: LedgerEventEntity,
        incoming: LedgerEventEntity
    ) {
        LedgerTransferPairValidator.validate(
            outgoing,
            incoming,
            correctionOfTransferId = originalTransferId
        )
        validateNewEvent(outgoing, allowTransfer = true)
        validateNewEvent(incoming, allowTransfer = true)
        require(getLedgerEvent(outgoing.id) == null && getLedgerEvent(incoming.id) == null) {
            "Duplicate correction event ID"
        }
        val current = getLedgerEvents(outgoing.portfolioId).map { it.toDomain() }
        val originalLegs = current.filter { it.transferId == originalTransferId }
        require(originalLegs.size == 2 &&
            originalLegs.all { it.type == LedgerType.TRANSFER_OUT || it.type == LedgerType.TRANSFER_IN }) {
            "Original transfer does not exist as a complete pair"
        }
        require(originalLegs.all { it.reversesTransferId == null }) {
            "A transfer correction cannot correct another correction"
        }
        LedgerProjector.projectDetailed(current + outgoing.toDomain() + incoming.toDomain())
        insertLedgerEvent(outgoing)
        insertLedgerEvent(incoming)
    }

    private suspend fun validateNewEvent(event: LedgerEventEntity, allowTransfer: Boolean) {
        require(event.id.isNotBlank() && event.portfolioId.isNotBlank()) { "Event and portfolio IDs are required" }
        require(getPortfolio(event.portfolioId) != null) { "Unknown portfolio: ${event.portfolioId}" }
        require(getLedgerEvent(event.id) == null) { "Duplicate ledger event ID: ${event.id}" }
        require(event.currency.matches(Regex("[A-Z]{3}"))) { "Invalid currency" }
        val type = LedgerType.valueOf(event.type)
        val attribution = AccountAttribution.valueOf(event.accountAttribution)
        when (attribution) {
            AccountAttribution.ACCOUNT -> {
                val accountId = event.brokerAccountId
                require(!accountId.isNullOrBlank()) { "$type requires a broker account" }
                require(isBrokerAccountLinked(event.portfolioId, accountId)) {
                    "Broker account $accountId is not linked to portfolio ${event.portfolioId}"
                }
            }
            AccountAttribution.PORTFOLIO -> {
                require(event.brokerAccountId == null) { "PORTFOLIO attribution cannot reference an account" }
                require(type == LedgerType.DEPOSIT || type == LedgerType.WITHDRAWAL) {
                    "Only DEPOSIT/WITHDRAWAL can use PORTFOLIO attribution"
                }
            }
            AccountAttribution.LEGACY_UNATTRIBUTED -> throw IllegalArgumentException(
                "LEGACY_UNATTRIBUTED is reserved for rows migrated from schema v1"
            )
        }
        when (type) {
            LedgerType.BUY, LedgerType.SELL -> {
                require(attribution == AccountAttribution.ACCOUNT) { "$type requires ACCOUNT attribution" }
                val instrumentId = event.instrumentId ?: throw IllegalArgumentException("$type requires an instrument")
                val instrument = getInstrument(instrumentId) ?: throw IllegalArgumentException("Unknown instrument: $instrumentId")
                val listingId = event.listingId
                if (listingId == null) {
                    // Temporary compatibility for the legacy UI; new listing-aware entry uses explicit listing IDs.
                    require(instrument.currency == event.currency) { "Legacy event currency must match instrument currency" }
                } else {
                    val listing = getListing(listingId) ?: throw IllegalArgumentException("Unknown listing: $listingId")
                    require(listing.instrumentId == instrumentId) { "Listing must belong to the event instrument" }
                    val domainListing = listing.toDomain()
                    InstrumentReferenceValidator.validateListing(domainListing)
                    require(InstrumentReferenceValidator.isListingTradable(domainListing, event.occurredAtEpochMillis)) {
                        "Listing is not active and valid at the trade timestamp"
                    }
                    require(listing.tradingCurrency == event.currency) { "Event currency must match listing trading currency" }
                }
            }
            LedgerType.DEPOSIT, LedgerType.WITHDRAWAL -> {
                require(event.instrumentId == null && event.listingId == null) { "$type cannot reference an instrument or listing" }
                require(BigDecimal(event.quantity).signum() == 0 && BigDecimal(event.unitPrice).signum() == 0 &&
                    BigDecimal(event.fee).signum() == 0) { "$type cannot contain quantity, price or fee" }
            }
            LedgerType.TRANSFER_OUT, LedgerType.TRANSFER_IN -> {
                require(allowTransfer) { "Transfers must be appended as an atomic pair" }
                require(attribution == AccountAttribution.ACCOUNT) { "Transfers require ACCOUNT attribution" }
                require(event.instrumentId == null && event.listingId == null && BigDecimal(event.quantity).signum() == 0 &&
                    BigDecimal(event.unitPrice).signum() == 0 && BigDecimal(event.fee).signum() == 0) {
                    "Transfers cannot contain instrument, quantity, price or fee"
                }
                require(!event.transferId.isNullOrBlank()) { "Transfers require a transfer ID" }
                require(event.reversesEventId == null) {
                    "A transfer leg cannot use an individual event reversal"
                }
            }
        }
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS listings (
                id TEXT NOT NULL PRIMARY KEY,
                instrumentId TEXT NOT NULL,
                mic TEXT NOT NULL,
                localSymbol TEXT NOT NULL,
                tradingCurrency TEXT NOT NULL,
                timezone TEXT NOT NULL,
                calendarId TEXT NOT NULL,
                status TEXT NOT NULL,
                validFromEpochMillis INTEGER,
                validToEpochMillis INTEGER,
                FOREIGN KEY(instrumentId) REFERENCES instruments(id) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_listings_instrumentId ON listings(instrumentId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_listings_mic_localSymbol_tradingCurrency ON listings(mic, localSymbol, tradingCurrency)")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS provider_instrument_mappings (
                id TEXT NOT NULL PRIMARY KEY,
                providerId TEXT NOT NULL,
                listingId TEXT NOT NULL,
                providerSymbol TEXT NOT NULL,
                providerExchange TEXT,
                validFromEpochMillis INTEGER,
                validToEpochMillis INTEGER,
                verifiedAtEpochMillis INTEGER,
                verificationMethod TEXT NOT NULL,
                status TEXT NOT NULL,
                FOREIGN KEY(listingId) REFERENCES listings(id) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_provider_instrument_mappings_listingId ON provider_instrument_mappings(listingId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_provider_instrument_mappings_providerId ON provider_instrument_mappings(providerId)")
        db.execSQL("ALTER TABLE ledger_events ADD COLUMN listingId TEXT REFERENCES listings(id) ON UPDATE NO ACTION ON DELETE RESTRICT")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_ledger_events_listingId ON ledger_events(listingId)")
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE ledger_events_v2 (
                id TEXT NOT NULL PRIMARY KEY,
                portfolioId TEXT NOT NULL,
                instrumentId TEXT,
                type TEXT NOT NULL,
                currency TEXT NOT NULL,
                quantity TEXT NOT NULL,
                unitPrice TEXT NOT NULL,
                fee TEXT NOT NULL,
                cashAmount TEXT NOT NULL,
                occurredAtEpochMillis INTEGER NOT NULL,
                reversesEventId TEXT,
                brokerAccountId TEXT,
                accountAttribution TEXT NOT NULL,
                transferId TEXT,
                reversesTransferId TEXT,
                FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE RESTRICT,
                FOREIGN KEY(instrumentId) REFERENCES instruments(id) ON UPDATE NO ACTION ON DELETE RESTRICT,
                FOREIGN KEY(portfolioId, brokerAccountId) REFERENCES portfolio_broker_accounts(portfolioId, brokerAccountId) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
        """.trimIndent())
        db.execSQL("""
            INSERT INTO ledger_events_v2 (
                id, portfolioId, instrumentId, type, currency, quantity, unitPrice, fee,
                cashAmount, occurredAtEpochMillis, reversesEventId, brokerAccountId,
                accountAttribution, transferId, reversesTransferId
            )
            SELECT id, portfolioId, instrumentId, type, currency, quantity, unitPrice, fee,
                cashAmount, occurredAtEpochMillis, reversesEventId, NULL,
                'LEGACY_UNATTRIBUTED', NULL, NULL
            FROM ledger_events
        """.trimIndent())
        db.execSQL("DROP TABLE ledger_events")
        db.execSQL("ALTER TABLE ledger_events_v2 RENAME TO ledger_events")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_ledger_events_portfolioId ON ledger_events(portfolioId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_ledger_events_instrumentId ON ledger_events(instrumentId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_ledger_events_portfolioId_occurredAtEpochMillis ON ledger_events(portfolioId, occurredAtEpochMillis)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_ledger_events_portfolioId_brokerAccountId_occurredAtEpochMillis ON ledger_events(portfolioId, brokerAccountId, occurredAtEpochMillis)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_ledger_events_transferId ON ledger_events(transferId)")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS portfolio_valuation_snapshots (
                id TEXT NOT NULL PRIMARY KEY,
                portfolioId TEXT NOT NULL,
                valuationDateUtc TEXT NOT NULL,
                valuationAtEpochMillis INTEGER NOT NULL,
                capturedAtEpochMillis INTEGER NOT NULL,
                baseCurrency TEXT NOT NULL,
                totalEquityBase TEXT NOT NULL,
                marketValueBase TEXT NOT NULL,
                cashValueBase TEXT NOT NULL,
                externalFlowsBase TEXT NOT NULL,
                fxSelectionPolicyVersion TEXT NOT NULL,
                provenanceDigest TEXT NOT NULL,
                maxDataAgeMillis INTEGER NOT NULL,
                performancePayload TEXT NOT NULL,
                FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_portfolio_valuation_snapshots_portfolioId_valuationDateUtc ON portfolio_valuation_snapshots(portfolioId, valuationDateUtc)")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS instrument_asset_classifications (
                id TEXT NOT NULL PRIMARY KEY,
                instrumentId TEXT NOT NULL,
                assetClass TEXT NOT NULL,
                taxonomyVersion TEXT NOT NULL,
                sourceId TEXT NOT NULL,
                verifiedAtEpochMillis INTEGER NOT NULL,
                verificationMethod TEXT NOT NULL,
                evidenceReference TEXT,
                validFromEpochMillis INTEGER NOT NULL,
                validToEpochMillis INTEGER,
                FOREIGN KEY(instrumentId) REFERENCES instruments(id) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_instrument_asset_classifications_instrumentId ON instrument_asset_classifications(instrumentId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_instrument_asset_classifications_instrumentId_verifiedAtEpochMillis_validFromEpochMillis ON instrument_asset_classifications(instrumentId, verifiedAtEpochMillis, validFromEpochMillis)")
    }
}


val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS paper_trading_state (
            accountId TEXT NOT NULL PRIMARY KEY, portfolioId TEXT NOT NULL,
            schemaVersion INTEGER NOT NULL, statePayload TEXT NOT NULL,
            updatedAtEpochMillis INTEGER NOT NULL,
            FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE CASCADE
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_trading_state_portfolioId ON paper_trading_state(portfolioId)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS paper_order_proposals (
            id TEXT NOT NULL PRIMARY KEY, portfolioId TEXT NOT NULL, brokerAccountId TEXT NOT NULL,
            instrumentId TEXT NOT NULL, listingId TEXT NOT NULL, requestPayload TEXT NOT NULL,
            status TEXT NOT NULL, createdAtEpochMillis INTEGER NOT NULL, decidedAtEpochMillis INTEGER,
            decidedBy TEXT, decisionNote TEXT,
            FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE CASCADE
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_order_proposals_portfolioId ON paper_order_proposals(portfolioId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_order_proposals_status ON paper_order_proposals(status)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS paper_order_records (
            id TEXT NOT NULL PRIMARY KEY, proposalId TEXT NOT NULL, portfolioId TEXT NOT NULL,
            brokerAccountId TEXT NOT NULL, clientOrderId TEXT NOT NULL, orderPayload TEXT NOT NULL,
            status TEXT NOT NULL, createdAtEpochMillis INTEGER NOT NULL, updatedAtEpochMillis INTEGER NOT NULL,
            FOREIGN KEY(proposalId) REFERENCES paper_order_proposals(id) ON UPDATE NO ACTION ON DELETE RESTRICT
        )""".trimIndent())
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_paper_order_records_brokerAccountId_clientOrderId ON paper_order_records(brokerAccountId, clientOrderId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_order_records_portfolioId ON paper_order_records(portfolioId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_order_records_proposalId ON paper_order_records(proposalId)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS paper_execution_records (
            executionId TEXT NOT NULL PRIMARY KEY, orderId TEXT NOT NULL, portfolioId TEXT NOT NULL,
            brokerAccountId TEXT NOT NULL, instrumentId TEXT NOT NULL, listingId TEXT NOT NULL,
            side TEXT NOT NULL, quantity TEXT NOT NULL, price TEXT NOT NULL, fee TEXT NOT NULL,
            currency TEXT NOT NULL, executedAtEpochMillis INTEGER NOT NULL, ledgerEventId TEXT NOT NULL,
            FOREIGN KEY(orderId) REFERENCES paper_order_records(id) ON UPDATE NO ACTION ON DELETE RESTRICT
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_execution_records_orderId ON paper_execution_records(orderId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_execution_records_portfolioId ON paper_execution_records(portfolioId)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_paper_execution_records_ledgerEventId ON paper_execution_records(ledgerEventId)")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS execution_audit_events (
            eventId TEXT NOT NULL PRIMARY KEY,
            sequenceNumber INTEGER NOT NULL,
            correlationId TEXT NOT NULL,
            portfolioId TEXT NOT NULL,
            brokerAccountId TEXT,
            proposalId TEXT,
            orderId TEXT,
            executionId TEXT,
            eventType TEXT NOT NULL,
            outcome TEXT NOT NULL,
            occurredAtEpochMillis INTEGER NOT NULL,
            reasonCodes TEXT NOT NULL,
            riskProfileId TEXT,
            riskProfileVersion INTEGER,
            sourceId TEXT,
            FOREIGN KEY(portfolioId) REFERENCES portfolios(id) ON UPDATE NO ACTION ON DELETE RESTRICT
        )""".trimIndent())
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_execution_audit_events_portfolioId_sequenceNumber ON execution_audit_events(portfolioId, sequenceNumber)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_execution_audit_events_correlationId ON execution_audit_events(correlationId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_execution_audit_events_proposalId ON execution_audit_events(proposalId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_execution_audit_events_orderId ON execution_audit_events(orderId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_execution_audit_events_executionId ON execution_audit_events(executionId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_execution_audit_events_occurredAtEpochMillis ON execution_audit_events(occurredAtEpochMillis)")
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS backtest_walk_forward_evaluations (
            evaluationId TEXT NOT NULL PRIMARY KEY,
            datasetId TEXT NOT NULL,
            datasetVersion TEXT NOT NULL,
            datasetFingerprint TEXT NOT NULL,
            strategyId TEXT NOT NULL,
            strategyVersion TEXT NOT NULL,
            configurationFingerprint TEXT NOT NULL,
            evaluationPayload TEXT NOT NULL,
            createdAtEpochMillis INTEGER NOT NULL
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_backtest_walk_forward_evaluations_datasetId_datasetVersion_createdAtEpochMillis ON backtest_walk_forward_evaluations(datasetId, datasetVersion, createdAtEpochMillis)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_backtest_walk_forward_evaluations_strategyId_strategyVersion_createdAtEpochMillis ON backtest_walk_forward_evaluations(strategyId, strategyVersion, createdAtEpochMillis)")
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS backtest_datasets (
            datasetId TEXT NOT NULL,
            datasetVersion TEXT NOT NULL,
            contentFingerprint TEXT NOT NULL,
            manifestPayload TEXT NOT NULL,
            canonicalBarsPayload TEXT NOT NULL,
            capturedAtEpochMillis INTEGER NOT NULL,
            PRIMARY KEY(datasetId, datasetVersion)
        )""".trimIndent())
    }
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS backtest_experiments (
            experimentId TEXT NOT NULL PRIMARY KEY,
            datasetId TEXT NOT NULL,
            datasetVersion TEXT NOT NULL,
            datasetFingerprint TEXT NOT NULL,
            strategyId TEXT NOT NULL,
            strategyVersion TEXT NOT NULL,
            configurationFingerprint TEXT NOT NULL,
            requestPayload TEXT NOT NULL,
            resultPayload TEXT NOT NULL,
            createdAtEpochMillis INTEGER NOT NULL
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_backtest_experiments_datasetId_datasetVersion_createdAtEpochMillis ON backtest_experiments(datasetId, datasetVersion, createdAtEpochMillis)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_backtest_experiments_strategyId_strategyVersion_createdAtEpochMillis ON backtest_experiments(strategyId, strategyVersion, createdAtEpochMillis)")
    }
}

/**
 * Every migration of [PortfolioDatabase], in order. Production code and migration
 * tests must both use this list so a new schema version cannot be registered in
 * one place and forgotten in the other.
 */
val PORTFOLIO_DATABASE_MIGRATIONS: Array<Migration> = arrayOf(
    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
    MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
    MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15
)

@Database(
    entities = [
        PortfolioEntity::class, PortfolioValuationSnapshotEntity::class, BrokerAccountEntity::class,
        PortfolioBrokerAccountCrossRef::class, InstrumentEntity::class, AssetClassificationEntity::class,
        ListingEntity::class, ProviderInstrumentMappingEntity::class, LedgerEventEntity::class,
        PaperTradingStateEntity::class, PaperOrderProposalEntity::class, PaperOrderRecordEntity::class,
        PaperExecutionRecordEntity::class, ExecutionAuditEventEntity::class, BacktestExperimentEntity::class,
        BacktestDatasetEntity::class, BacktestWalkForwardEvaluationEntity::class, RiskProfileEntity::class,
        KillSwitchChangeEntity::class, PreTradeDecisionEntity::class
    ],
    version = 15,
    exportSchema = true
)
abstract class PortfolioDatabase : RoomDatabase() {
    abstract fun portfolioDao(): PortfolioDao
    abstract fun portfolioValuationSnapshotDao(): PortfolioValuationSnapshotDao
    abstract fun backtestExperimentDao(): BacktestExperimentDao
    abstract fun backtestDatasetDao(): BacktestDatasetDao
    abstract fun backtestWalkForwardEvaluationDao(): BacktestWalkForwardEvaluationDao
    abstract fun riskProfileDao(): RiskProfileDao
    abstract fun killSwitchDao(): KillSwitchDao
    abstract fun preTradeDecisionDao(): PreTradeDecisionDao

    companion object {
        @Volatile private var INSTANCE: PortfolioDatabase? = null

        /** The database file name; a staged restore replaces this file (#256). */
        const val FILE_NAME = "aportiq.db"

        fun get(context: Context): PortfolioDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: run {
                // A restore staged by the previous run replaces the file before Room opens it (#256).
                PortfolioBackup.applyPendingRestore(context.applicationContext.getDatabasePath(FILE_NAME))
                Room.databaseBuilder(context.applicationContext, PortfolioDatabase::class.java, FILE_NAME)
                    .addMigrations(*PORTFOLIO_DATABASE_MIGRATIONS)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
