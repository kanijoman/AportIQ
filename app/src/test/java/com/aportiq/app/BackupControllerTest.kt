package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.data.PortfolioBackup
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.domain.BackupCodec
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class BackupControllerTestApplication : Application()

/** #256: the screen-facing backup flow validates the passphrase, never leaves a half restore and speaks Spanish. */
@RunWith(RobolectricTestRunner::class)
@Config(application = BackupControllerTestApplication::class)
class BackupControllerTest {
    private val passphrase = "una contraseña larga y privada"
    private lateinit var dir: File
    private lateinit var database: PortfolioDatabase
    private lateinit var target: File

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        dir = File(context.cacheDir, "backup-controller-${UUID.randomUUID()}").also { it.mkdirs() }
        database = Room.databaseBuilder(context, PortfolioDatabase::class.java, File(dir, "live.db").absolutePath)
            .allowMainThreadQueries().build()
        target = File(dir, "target.db")
    }

    @After fun tearDown() {
        database.close()
        dir.deleteRecursively()
    }

    private val schema get() = database.openHelper.readableDatabase.version

    private fun controller(iterations: Int = 1_000) = BackupController(
        database, dir, target, now = { 1_797_000_000_000L }, iterations = iterations
    )

    private fun exported(): ByteArray {
        var bytes: ByteArray? = null
        val outcome = runBlocking {
            controller().export(passphrase.toCharArray(), passphrase.toCharArray()) { bytes = it }
        }
        assertTrue(outcome.message, outcome.success)
        return requireNotNull(bytes)
    }

    @Test fun exportWritesAnEncryptedBackupAndSaysSo() {
        val bytes = exported()
        assertTrue(bytes.size > 1024)
        assertEquals(schema, BackupCodec.open(bytes, passphrase.toCharArray()).manifest.schemaVersion)
        val outcome = runBlocking {
            controller().export(passphrase.toCharArray(), passphrase.toCharArray()) {}
        }
        assertEquals("Copia cifrada guardada. Guarda la contraseña: sin ella no se puede abrir.", outcome.message)
    }

    @Test fun aShortOrUnconfirmedPassphraseWritesNothing() {
        var written = false
        val short = runBlocking { controller().export("corta".toCharArray(), "corta".toCharArray()) { written = true } }
        val mismatch = runBlocking {
            controller().export(passphrase.toCharArray(), "otra distinta larga".toCharArray()) { written = true }
        }

        assertFalse(short.success)
        assertEquals("La contraseña necesita al menos 12 caracteres.", short.message)
        assertFalse(mismatch.success)
        assertEquals("La contraseña y su confirmación no coinciden.", mismatch.message)
        assertFalse(written)
    }

    @Test fun passphraseArraysAreWipedAfterUse() {
        val secret = passphrase.toCharArray()
        val confirmation = passphrase.toCharArray()
        runBlocking { controller().export(secret, confirmation) {} }
        assertTrue(secret.all { it == '\u0000' } && confirmation.all { it == '\u0000' })
    }

    @Test fun restoreStagesTheBackupForTheNextStart() {
        val bytes = exported()
        val outcome = runBlocking { controller().stageRestore(passphrase.toCharArray()) { bytes } }

        assertTrue(outcome.message, outcome.success)
        assertTrue(PortfolioBackup.hasPendingRestore(target))
        assertEquals(
            "Copia verificada. Cierra la app del todo y ábrela de nuevo para completar la restauración; " +
                "hasta entonces los cambios nuevos se perderán.",
            outcome.message
        )
    }

    @Test fun aWrongPassphraseOrDamagedFileIsRefused() {
        val bytes = exported()
        val wrong = runBlocking { controller().stageRestore("otra contraseña larga".toCharArray()) { bytes } }
        val damaged = runBlocking {
            controller().stageRestore(passphrase.toCharArray()) { bytes.copyOf().also { it[bytes.size - 1] = 0 } }
        }

        assertEquals("Contraseña incorrecta o copia dañada.", wrong.message)
        assertEquals("Contraseña incorrecta o copia dañada.", damaged.message)
        assertFalse(wrong.success || damaged.success)
        assertFalse(PortfolioBackup.hasPendingRestore(target))
    }

    @Test fun aFileThatIsNotABackupIsRefused() {
        val outcome = runBlocking { controller().stageRestore(passphrase.toCharArray()) { ByteArray(300) { 3 } } }
        assertEquals("El archivo no es una copia de AportIQ válida.", outcome.message)
        assertFalse(outcome.success)
    }

    @Test fun aBackupFromANewerAppExplainsItself() {
        val newer = BackupCodec.seal(ByteArray(2048) { 9 }, schema + 1, 1L, passphrase.toCharArray(), 1_000)
        val outcome = runBlocking { controller().stageRestore(passphrase.toCharArray()) { newer } }
        assertEquals(
            "La copia es de una versión más reciente de la app: actualiza AportIQ antes de restaurarla.",
            outcome.message
        )
    }

    @Test fun anUnreadableFileIsReportedWithoutCrashing() {
        val outcome = runBlocking { controller().stageRestore(passphrase.toCharArray()) { throw IOException("gone") } }
        assertEquals("No se pudo leer el archivo seleccionado.", outcome.message)
        assertFalse(outcome.success)
    }
}
