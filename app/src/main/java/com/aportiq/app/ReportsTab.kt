package com.aportiq.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun ReportsTab(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    if (screenState.selectedPortfolio == null) {
        NoPortfolioSelected()
        return
    }
    MarketDataSection(portfolioViewModel, screenState)
    HorizontalDivider()
    PeriodicReportsSection(portfolioViewModel, screenState)
}

@Composable
private fun MarketDataSection(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    var eodhdToken by rememberSaveable { mutableStateOf("") }
    Text("Datos de mercado EODHD", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = eodhdToken,
        onValueChange = { eodhdToken = it },
        label = { Text(if (screenState.eodhdTokenConfigured) "Actualizar token EODHD" else "Token API EODHD") },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                portfolioViewModel.saveEodhdToken(eodhdToken)
                eodhdToken = ""
            },
            enabled = eodhdToken.isNotBlank()
        ) { Text("Guardar token cifrado") }
        Button(
            onClick = portfolioViewModel::syncEodhdPrices,
            enabled = screenState.eodhdTokenConfigured && !screenState.eodhdSyncInProgress
        ) { Text(if (screenState.eodhdSyncInProgress) "Sincronizando…" else "Sincronizar cierres EOD") }
    }
    Text(screenState.marketDataStatus, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun PeriodicReportsSection(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    Text("Informes periódicos", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = portfolioViewModel::generatePeriodicReport) { Text("Informe de cartera") }
        Button(
            onClick = portfolioViewModel::generateGlobalPeriodicReport,
            enabled = screenState.portfolios.isNotEmpty()
        ) { Text("Informe global") }
    }
    Text(screenState.periodicReportSummary, style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(
        onClick = portfolioViewModel::sharePeriodicReportCsv,
        enabled = screenState.periodicReportCsv != null
    ) { Text("Compartir / exportar CSV") }
}
