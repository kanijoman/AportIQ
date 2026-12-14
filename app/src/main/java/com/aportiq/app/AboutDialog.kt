package com.aportiq.app

import android.content.pm.ApplicationInfo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.pm.PackageInfoCompat

/** «Acerca de» (#349): which build is installed, read from the package itself. */
@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val lines = AboutText.lines(
        versionName = info.versionName ?: "desconocida",
        versionCode = PackageInfoCompat.getLongVersionCode(info),
        debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Acerca de") },
        text = { SummaryBlock(lines.joinToString("\n")) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } }
    )
}
