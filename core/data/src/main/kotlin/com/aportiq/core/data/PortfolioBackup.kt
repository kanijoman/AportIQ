package com.aportiq.core.data

import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.aportiq.core.domain.BackupCodec
import com.aportiq.core.domain.BackupFormatException
import com.aportiq.core.domain.BackupManifest
import com.aportiq.core.domain.BackupVersionException
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Encrypted backup and restore of the portfolio database (#256): ledger, paper state, risk profiles, decisions and
 * audit. FX and price caches are not included; they are downloaded again.
 *
 * Export takes a consistent snapshot of the live database (`VACUUM INTO`, which also sees the write-ahead log).
 * Restore never swaps the database in a running app: [stageRestore] decrypts and verifies the backup and leaves it
 * beside the database, and [applyPendingRestore] moves it into place at the next start, before Room opens the file.
 * The replaced database is kept as `<name>.before-restore`.
 */
object PortfolioBackup {
    private const val PENDING_SUFFIX = ".restore"
    private const val CHECK_SUFFIX = ".restore-check"
    private const val FALLBACK_SUFFIX = ".before-restore"
    private val requiredTables = listOf("portfolios", "ledger_events", "broker_accounts")

    fun export(
        database: PortfolioDatabase,
        workDir: File,
        createdAtEpochMillis: Long,
        passphrase: CharArray,
        iterations: Int = BackupCodec.DEFAULT_ITERATIONS
    ): ByteArray {
        val snapshot = File(workDir, "export-${UUID.randomUUID()}.db")
        try {
            val live = database.openHelper.writableDatabase
            live.execSQL("VACUUM INTO ?", arrayOf(snapshot.absolutePath))
            return BackupCodec.seal(snapshot.readBytes(), live.version, createdAtEpochMillis, passphrase, iterations)
        } finally {
            snapshot.delete()
        }
    }

    /**
     * Decrypts and verifies [sealed] and leaves it ready to replace [databaseFile] at the next start. Nothing is left
     * behind when it is refused: wrong passphrase, altered file, not a database, damaged, or made by a newer app.
     */
    fun stageRestore(
        sealed: ByteArray,
        passphrase: CharArray,
        databaseFile: File,
        currentSchemaVersion: Int
    ): BackupManifest {
        val opened = BackupCodec.open(sealed, passphrase)
        if (opened.manifest.schemaVersion > currentSchemaVersion) {
            throw BackupVersionException()
        }
        val check = sibling(databaseFile, CHECK_SUFFIX)
        try {
            check.writeBytes(opened.database)
            requireValidDatabase(check, opened.manifest.schemaVersion)
            val pending = sibling(databaseFile, PENDING_SUFFIX)
            Files.move(check.toPath(), pending.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            check.delete()
        }
        return opened.manifest
    }

    fun hasPendingRestore(databaseFile: File): Boolean = sibling(databaseFile, PENDING_SUFFIX).exists()

    /** Moves a staged restore into place; true when one was applied. Call before the database is opened. */
    fun applyPendingRestore(databaseFile: File): Boolean {
        val pending = sibling(databaseFile, PENDING_SUFFIX)
        if (!pending.exists()) return false
        val fallback = sibling(databaseFile, FALLBACK_SUFFIX)
        if (databaseFile.exists()) {
            Files.move(databaseFile.toPath(), fallback.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        listOf("-wal", "-shm", "-journal").forEach { sibling(databaseFile, it).delete() }
        Files.move(pending.toPath(), databaseFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return true
    }

    private fun sibling(databaseFile: File, suffix: String) = File(databaseFile.parentFile, databaseFile.name + suffix)

    private fun requireValidDatabase(file: File, expectedVersion: Int) {
        val valid = try {
            SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.version == expectedVersion && integrityIsOk(db) && requiredTables.all { tableExists(db, it) }
            }
        } catch (_: SQLiteException) {
            false
        }
        if (!valid) throw BackupFormatException("The backup does not contain a valid portfolio database")
    }

    private fun integrityIsOk(db: SQLiteDatabase): Boolean =
        db.rawQuery("PRAGMA integrity_check", null).use { it.moveToFirst() && it.getString(0) == "ok" }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean = DatabaseUtils.longForQuery(
        db, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)
    ) > 0
}
