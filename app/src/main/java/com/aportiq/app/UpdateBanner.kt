package com.aportiq.app

import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/**
 * Non-modal notice of a newer version on Play (#336). Nothing here starts on its own: the download begins with
 * «Actualizar» and the restart with «Reiniciar», so an approval in progress is never interrupted.
 */
@Composable
fun UpdateBanner(controller: AppUpdateController) {
    val prompt by controller.prompt.collectAsState()
    val scope = rememberCoroutineScope()
    val banner = AppUpdateText.of(prompt) ?: return
    DataCard("Actualización") {
        StatusMessage(banner.message)
        ChipRow {
            banner.action?.let { label ->
                Button(onClick = {
                    if (prompt == UpdatePrompt.RESTART) controller.restart() else scope.launch { controller.accept() }
                }) { Text(label) }
            }
            banner.dismiss?.let { label -> OutlinedButton(onClick = controller::dismiss) { Text(label) } }
        }
    }
}
