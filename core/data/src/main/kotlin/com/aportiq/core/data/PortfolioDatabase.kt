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
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import java.math.BigDecimal
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "portfolios", indices = [Index("name")])
data class PortfolioEntity(
    @PrimaryKey val id: String,
    val name: String,
    val baseCurrency: String,
    val createdAtEpochMillis: Long
)

@Entity(tableName = "broker_accounts", indices = [Index("provider")])
data class BrokerAccountEntity(
    @PrimaryKey val id: String,
    val provider: String,
    val displayName: String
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

@Entity(tableName = "ledger_events",
    foreignKeys = [
        ForeignKey(entity = PortfolioEntity::class, parentColumns = ["id"], childColumns = ["portfolioId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = InstrumentEntity::class, parentColumns = ["id"], childColumns = ["instrumentId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("portfolioId"), Index("instrumentId"), Index(value = ["portfolioId", "occurredAtEpochMillis"])])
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
    val reversesEventId: String? = null
)

@Dao
interface PortfolioDao {
    @Insert suspend fun insertPortfolio(portfolio: PortfolioEntity)
    @Query("SELECT * FROM portfolios ORDER BY createdAtEpochMillis DESC, id") fun observePortfolios(): Flow<List<PortfolioEntity>>
    @Query("SELECT * FROM portfolios WHERE id = :id LIMIT 1") suspend fun getPortfolio(id: String): PortfolioEntity?
    @Insert suspend fun insertInstrument(instrument: InstrumentEntity)
    @Query("SELECT * FROM instruments WHERE symbol = :symbol AND currency = :currency LIMIT 1") suspend fun findInstrument(symbol: String, currency: String): InstrumentEntity?
    @Query("SELECT * FROM instruments WHERE id = :id LIMIT 1") suspend fun getInstrument(id: String): InstrumentEntity?
    @Insert suspend fun insertLedgerEvent(event: LedgerEventEntity)
    @Query("SELECT * FROM ledger_events WHERE portfolioId = :portfolioId ORDER BY occurredAtEpochMillis, id") suspend fun getLedgerEvents(portfolioId: String): List<LedgerEventEntity>

    /**
     * Validates the complete portfolio ledger and appends the event atomically.
     * Instrument currency is checked against the event before projecting it.
     */
    @Transaction
    suspend fun appendValidatedLedgerEvent(event: LedgerEventEntity) {
        require(event.id.isNotBlank() && event.portfolioId.isNotBlank()) { "Event and portfolio IDs are required" }
        val type = LedgerType.valueOf(event.type)
        when (type) {
            LedgerType.BUY, LedgerType.SELL -> {
                val instrumentId = event.instrumentId
                    ?: throw IllegalArgumentException("$type requires an instrument")
                val instrument = getInstrument(instrumentId)
                    ?: throw IllegalArgumentException("Unknown instrument: $instrumentId")
                require(instrument.currency == event.currency) {
                    "Event currency must match instrument currency"
                }
            }
            LedgerType.DEPOSIT, LedgerType.WITHDRAWAL -> require(event.instrumentId == null) {
                "$type cannot reference an instrument"
            }
        }

        val current = getLedgerEvents(event.portfolioId).map { it.toDomainEvent() }
        LedgerProjector.project(current + event.toDomainEvent())
        insertLedgerEvent(event)
    }
}

private fun LedgerEventEntity.toDomainEvent() = LedgerEvent(
    type = LedgerType.valueOf(type),
    currency = currency,
    cashAmount = BigDecimal(cashAmount),
    instrumentId = instrumentId,
    quantity = BigDecimal(quantity),
    unitPrice = BigDecimal(unitPrice),
    fee = BigDecimal(fee),
    occurredAtEpochMillis = occurredAtEpochMillis,
)

@Database(
    entities = [PortfolioEntity::class, BrokerAccountEntity::class, PortfolioBrokerAccountCrossRef::class, InstrumentEntity::class, LedgerEventEntity::class],
    version = 1,
    exportSchema = true
)
abstract class PortfolioDatabase : RoomDatabase() {
    abstract fun portfolioDao(): PortfolioDao

    companion object {
        @Volatile private var INSTANCE: PortfolioDatabase? = null

        fun get(context: Context): PortfolioDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, PortfolioDatabase::class.java, "aportiq.db")
                .build()
                .also { INSTANCE = it }
        }
    }
}
