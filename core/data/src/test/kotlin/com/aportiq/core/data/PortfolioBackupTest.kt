package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.BackupCodec
import com.aportiq.core.domain.BackupDecryptionException
import com.aportiq.core.domain.BackupFormatException
import com.aportiq.core.domain.BackupVersionException
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #256: the ledger survives a backup → fresh install → restore round trip, and a bad backup never touches the data. */
@RunWith(RobolectricTestRunner::class)
class PortfolioBackupTest {
    private val passphrase = "una contraseña larga y privada".toCharArray()
    private val iterations = 1_000
    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var source: PortfolioDatabase

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "backup-test-${UUID.randomUUID()}").also { it.mkdirs() }
        source = open(File(dir, "source.db"))
    }

    @After fun tearDown() {
        source.close()
        dir.deleteRecursively()
    }

    private fun open(file: File) = Room.databaseBuilder(context, PortfolioDatabase::class.java, file.absolutePath)
        .allowMainThreadQueries().build()

    private suspend fun seed(db: PortfolioDatabase) {
        val portfolios = PortfolioRepository(db.portfolioDao())
        portfolios.createPortfolio("Cartera", "EUR")
        val portfolioId = portfolios.observePortfolios().first().single().id
        val account = portfolios.createManualBrokerAccount(portfolioId, "Cuenta", BrokerAccountMode.REAL)
        portfolios.appendEvent(
            LedgerEventEntity(
                "deposit-1", portfolioId, null, "DEPOSIT", "EUR", "0", "0", "0", "1234.56", 1L,
                brokerAccountId = account.id, accountAttribution = "ACCOUNT"
            )
        )
    }

    private val version get() = source.openHelper.readableDatabase.version

    private fun backup(): ByteArray =
        PortfolioBackup.export(source, dir, System.currentTimeMillis(), passphrase, iterations)

    private fun ledgerAmounts(db: PortfolioDatabase) = runBlocking {
        val repository = PortfolioRepository(db.portfolioDao())
        val portfolioId = repository.observePortfolios().first().single().id
        repository.ledgerEvents(portfolioId).map { it.id to it.cashAmount }
    }

    @Test fun aBackupRestoredOnAFreshInstallBringsTheLedgerBack() = runBlocking {
        seed(source)
        val sealed = backup()
        val fresh = File(dir, "fresh.db")

        val manifest = PortfolioBackup.stageRestore(sealed, passphrase, fresh, version)
        assertEquals(version, manifest.schemaVersion)
        assertTrue(PortfolioBackup.hasPendingRestore(fresh))
        assertTrue(PortfolioBackup.applyPendingRestore(fresh))
        assertFalse(PortfolioBackup.hasPendingRestore(fresh))

        val restored = open(fresh)
        try {
            assertEquals(listOf("deposit-1" to "1234.56"), ledgerAmounts(restored))
        } finally {
            restored.close()
        }
    }

    @Test fun theBackupSeesWritesStillSittingInTheWriteAheadLog() = runBlocking {
        seed(source)
        source.openHelper.writableDatabase.query("PRAGMA wal_autocheckpoint = 0").use { it.moveToFirst() }
        val repository = PortfolioRepository(source.portfolioDao())
        val portfolioId = repository.observePortfolios().first().single().id
        repository.appendEvent(
            LedgerEventEntity("deposit-2", portfolioId, null, "DEPOSIT", "EUR", "0", "0", "0", "10", 2L,
                accountAttribution = "PORTFOLIO")
        )
        val fresh = File(dir, "fresh.db")
        PortfolioBackup.stageRestore(backup(), passphrase, fresh, version)
        PortfolioBackup.applyPendingRestore(fresh)

        val restored = open(fresh)
        try {
            assertEquals(setOf("deposit-1", "deposit-2"), ledgerAmounts(restored).map { it.first }.toSet())
        } finally {
            restored.close()
        }
    }

    @Test fun aWrongPassphraseStagesNothing() = runBlocking {
        seed(source)
        val target = File(dir, "target.db")
        assertThrows(BackupDecryptionException::class.java) {
            PortfolioBackup.stageRestore(backup(), "otra contraseña larga".toCharArray(), target, 15)
        }
        assertFalse(PortfolioBackup.hasPendingRestore(target))
    }

    @Test fun aBackupThatDecryptsButIsNotADatabaseIsRefusedAndStagesNothing() {
        val target = File(dir, "target.db")
        val garbage = BackupCodec.seal(ByteArray(2048) { 7 }, 15, 1L, passphrase, iterations)

        assertThrows(BackupFormatException::class.java) {
            PortfolioBackup.stageRestore(garbage, passphrase, target, 15)
        }
        assertFalse(PortfolioBackup.hasPendingRestore(target))
        assertFalse(File(dir, "target.db.restore-check").exists())
    }

    @Test fun aBackupFromANewerVersionOfTheAppIsRefused() = runBlocking {
        seed(source)
        val target = File(dir, "target.db")
        val failure = assertThrows(BackupVersionException::class.java) {
            PortfolioBackup.stageRestore(backup(), passphrase, target, version - 1)
        }
        assertTrue(failure.message, failure.message!!.contains("newer"))
        assertFalse(PortfolioBackup.hasPendingRestore(target))
    }

    @Test fun applyingARestoreKeepsTheReplacedDatabaseAsAFallback() = runBlocking {
        seed(source)
        val target = File(dir, "target.db")
        target.writeText("previous database bytes")
        File(dir, "target.db-wal").writeText("stale wal")
        File(dir, "target.db-shm").writeText("stale shm")
        PortfolioBackup.stageRestore(backup(), passphrase, target, version)

        assertTrue(PortfolioBackup.applyPendingRestore(target))

        assertEquals("previous database bytes", File(dir, "target.db.before-restore").readText())
        assertFalse(File(dir, "target.db-wal").exists())
        assertFalse(File(dir, "target.db-shm").exists())
        assertTrue(target.length() > 1024)
    }

    @Test fun withoutAPendingRestoreNothingChanges() {
        val target = File(dir, "target.db").also { it.writeText("current") }
        assertFalse(PortfolioBackup.applyPendingRestore(target))
        assertEquals("current", target.readText())
    }
}
