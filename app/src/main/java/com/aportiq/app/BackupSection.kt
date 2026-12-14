package com.aportiq.app

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.aportiq.core.domain.BackupCodec
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.launch

private const val READ_CHUNK = 64 * 1024
private const val CONTAINER_OVERHEAD_BYTES = 1024 * 1024

/**
 * Encrypted backup of the ledger and its restore (#256). The passphrase lives only in this composable's memory
 * (`remember`, never `rememberSaveable`, so it never reaches saved instance state) and is wiped after each use.
 */
@Composable
fun BackupSection(controller: BackupController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var passphrase by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var outcome by remember { mutableStateOf<BackupOutcome?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun run(action: suspend () -> BackupOutcome) {
        busy = true
        scope.launch {
            outcome = action()
            passphrase = ""
            confirmation = ""
            busy = false
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri ->
        if (uri != null) {
            run { controller.export(passphrase.toCharArray(), confirmation.toCharArray()) { write(context, uri, it) } }
        }
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run { controller.stageRestore(passphrase.toCharArray()) { read(context, uri) } }
    }

    BackupControls(
        form = BackupForm(passphrase, confirmation, busy, outcome),
        onPassphrase = { passphrase = it },
        onConfirmation = { confirmation = it },
        onExport = { saveLauncher.launch("aportiq-copia-${LocalDate.now()}.aiqbak") },
        onPickBackup = { openLauncher.launch(arrayOf("*/*")) }
    )
}

private data class BackupForm(
    val passphrase: String,
    val confirmation: String,
    val busy: Boolean,
    val outcome: BackupOutcome?
)

@Composable
private fun BackupControls(
    form: BackupForm,
    onPassphrase: (String) -> Unit,
    onConfirmation: (String) -> Unit,
    onExport: () -> Unit,
    onPickBackup: () -> Unit
) {
    var confirmRestore by remember { mutableStateOf(false) }
    SectionTitle("Copia de seguridad cifrada")
    Text(
        "Guarda toda la base de la app (libro contable, paper, riesgo y auditoría) cifrada con una contraseña tuya. " +
            "Sin la contraseña no se puede abrir, y no hay forma de recuperarla. Los precios y tipos de cambio no se " +
            "incluyen: se vuelven a descargar.",
        style = MaterialTheme.typography.bodySmall
    )
    val label = "Contraseña de la copia (mínimo ${BackupCodec.MIN_PASSPHRASE_LENGTH} caracteres)"
    PasswordField(label, form.passphrase, onPassphrase)
    PasswordField("Repite la contraseña (solo para exportar)", form.confirmation, onConfirmation)
    ChipRow {
        Button(onClick = onExport, enabled = !form.busy && form.passphrase.isNotEmpty()) {
            Text("Exportar copia cifrada")
        }
        OutlinedButton(
            onClick = { confirmRestore = true },
            enabled = !form.busy && form.passphrase.isNotEmpty()
        ) { Text("Restaurar desde una copia…") }
    }
    if (form.busy) Text("Trabajando…", style = MaterialTheme.typography.bodySmall)
    form.outcome?.let { StatusMessage(it.message) }
    if (confirmRestore) {
        ConfirmDialog(
            title = "Restaurar una copia",
            text = "Se verificará la copia con la contraseña escrita y, al reiniciar la app, sustituirá TODOS los " +
                "datos actuales. Los datos actuales se guardan aparte como copia de emergencia en el dispositivo, " +
                "pero lo registrado después de verificar la copia y antes de reiniciar se perderá.",
            confirmLabel = "Elegir copia",
            onConfirm = {
                confirmRestore = false
                onPickBackup()
            },
            onDismiss = { confirmRestore = false }
        )
    }
}

@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

private const val BACKUP_MIME = "application/octet-stream"

private fun write(context: Context, uri: Uri, bytes: ByteArray) {
    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
        ?: throw IOException("No output stream")
}

/** Reads the chosen file, refusing anything larger than a backup can be (nothing unbounded goes into memory). */
private fun read(context: Context, uri: Uri): ByteArray {
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("No input stream")
    val limit = BackupCodec.MAX_DATABASE_BYTES + CONTAINER_OVERHEAD_BYTES
    input.use {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(READ_CHUNK)
        while (true) {
            val read = it.read(chunk)
            if (read < 0) break
            buffer.write(chunk, 0, read)
            if (buffer.size() > limit) throw IOException("File too large")
        }
        return buffer.toByteArray()
    }
}
