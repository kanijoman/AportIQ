package com.aportiq.core.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Whether an account holds the real book or a simulated one; the two never mix (#202). */
enum class BrokerAccountMode { REAL, PAPER }

@Entity(tableName = "broker_accounts", indices = [Index("provider")])
data class BrokerAccountEntity(
    @PrimaryKey val id: String,
    val provider: String,
    val displayName: String,
    @ColumnInfo(defaultValue = "'REAL'") val mode: BrokerAccountMode = BrokerAccountMode.REAL
)

/** #202: accounts with paper state, proposals or orders become PAPER; every other account is REAL. */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE broker_accounts ADD COLUMN mode TEXT NOT NULL DEFAULT 'REAL'")
        db.execSQL(
            """
            UPDATE broker_accounts SET mode = 'PAPER' WHERE id IN (
                SELECT accountId FROM paper_trading_state
                UNION SELECT brokerAccountId FROM paper_order_proposals
                UNION SELECT brokerAccountId FROM paper_order_records
            )
            """.trimIndent()
        )
    }
}
