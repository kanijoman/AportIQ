package com.aportiq.app

import android.database.sqlite.SQLiteException
import com.aportiq.core.data.PortfolioBackup
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.domain.BackupCodec
import com.aportiq.core.domain.BackupDecryptionException
import com.aportiq.core.domain.BackupException
import com.aportiq.core.domain.BackupFormatException
import com.aportiq.core.domain.BackupIntegrityException
import com.aportiq.core.domain.BackupVersionException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the screen shows after a backup action; [message] is Spanish and never carries data from the file. */
data class BackupOutcome(val success: Boolean, val message: String)

/**
 * The backup flow behind the screen (#256): validates the passphrase, runs the key derivation off the main thread,
 * wipes the passphrase afterwards and turns every failure into a Spanish message. Reading and writing the chosen file
 * is left to the caller ([export]'s `write`, [stageRestore]'s `read`), so it needs no Android URI.
 */
class BackupController(
    private val database: PortfolioDatabase,
    private val workDir: File,
    private val databaseFile: File,
    private val now: () -> Long,
    private val iterations: Int = BackupCodec.DEFAULT_ITERATIONS,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    suspend fun export(passphrase: CharArray, confirmation: CharArray, write: (ByteArray) -> Unit): BackupOutcome {
        try {
            val problem = passphraseProblem(passphrase, confirmation)
            return if (problem != null) refused(problem) else withContext(io) { sealAndWrite(passphrase, write) }
        } finally {
            wipe(passphrase, confirmation)
        }
    }

    private fun passphraseProblem(passphrase: CharArray, confirmation: CharArray): String? = when {
        passphrase.size < BackupCodec.MIN_PASSPHRASE_LENGTH ->
            "La contraseña necesita al menos ${BackupCodec.MIN_PASSPHRASE_LENGTH} caracteres."
        !passphrase.contentEquals(confirmation) -> "La contraseña y su confirmación no coinciden."
        else -> null
    }

    private fun sealAndWrite(passphrase: CharArray, write: (ByteArray) -> Unit): BackupOutcome = try {
        write(PortfolioBackup.export(database, workDir, now(), passphrase, iterations))
        BackupOutcome(true, "Copia cifrada guardada. Guarda la contraseña: sin ella no se puede abrir.")
    } catch (failure: IOException) {
        refused("No se pudo guardar el archivo: ${failure.javaClass.simpleName}.")
    } catch (failure: SQLiteException) {
        refused("No se pudo leer la base de datos: ${failure.javaClass.simpleName}.")
    }

    suspend fun stageRestore(passphrase: CharArray, read: () -> ByteArray): BackupOutcome {
        try {
            return withContext(io) {
                try {
                    PortfolioBackup.stageRestore(
                        read(), passphrase, databaseFile, database.openHelper.readableDatabase.version
                    )
                    BackupOutcome(
                        true,
                        "Copia verificada. Cierra la app del todo y ábrela de nuevo para completar la restauración; " +
                            "hasta entonces los cambios nuevos se perderán."
                    )
                } catch (_: IOException) {
                    refused("No se pudo leer el archivo seleccionado.")
                } catch (failure: BackupException) {
                    refused(describe(failure))
                }
            }
        } finally {
            wipe(passphrase)
        }
    }

    private fun describe(failure: BackupException): String = when (failure) {
        is BackupDecryptionException -> "Contraseña incorrecta o copia dañada."
        is BackupVersionException ->
            "La copia es de una versión más reciente de la app: actualiza AportIQ antes de restaurarla."
        is BackupFormatException -> "El archivo no es una copia de AportIQ válida."
        is BackupIntegrityException -> "La copia está dañada: su contenido no coincide con lo guardado."
        else -> "No se pudo abrir la copia."
    }

    private fun refused(message: String) = BackupOutcome(false, message)

    private fun wipe(vararg secrets: CharArray) = secrets.forEach { it.fill('\u0000') }
}
