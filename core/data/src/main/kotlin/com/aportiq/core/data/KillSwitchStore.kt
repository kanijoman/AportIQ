package com.aportiq.core.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aportiq.core.domain.KillSwitchChange

/** One change of the global kill switch (#293), append-only: the sequence orders changes with equal timestamps. */
@Entity(tableName = "kill_switch_changes")
data class KillSwitchChangeEntity(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    val active: Boolean,
    val changedAtEpochMillis: Long,
    val note: String?
) {
    fun toDomain() = KillSwitchChange(active, changedAtEpochMillis, note)
}

@Dao
interface KillSwitchDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(change: KillSwitchChangeEntity)

    @Query("SELECT * FROM kill_switch_changes ORDER BY sequence DESC LIMIT 1")
    suspend fun latest(): KillSwitchChangeEntity?

    @Query("SELECT * FROM kill_switch_changes ORDER BY sequence")
    suspend fun history(): List<KillSwitchChangeEntity>
}

/** #293: the kill-switch log. */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS kill_switch_changes (
                sequence INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, active INTEGER NOT NULL,
                changedAtEpochMillis INTEGER NOT NULL, note TEXT
            )
            """.trimIndent()
        )
    }
}

/** The global kill switch: never set means inactive; each change is a new row, never an update. */
class KillSwitchRepository(private val dao: KillSwitchDao) {
    suspend fun isActive(): Boolean = dao.latest()?.active ?: false

    suspend fun set(active: Boolean, changedAtEpochMillis: Long, note: String?) {
        require(changedAtEpochMillis >= 0L) { "Kill-switch timestamp cannot be negative" }
        dao.insert(KillSwitchChangeEntity(active = active, changedAtEpochMillis = changedAtEpochMillis, note = note))
    }

    suspend fun history(): List<KillSwitchChange> = dao.history().map { it.toDomain() }
}
