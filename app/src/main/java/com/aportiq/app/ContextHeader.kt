package com.aportiq.app

import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

/**
 * What every tab starts with (#342): the active portfolio and the active account with its kind in words, and the
 * controls to change either. The active account is the one operations are recorded in and paper orders go to.
 */
@Composable
fun ContextHeader(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    SectionTitle("AportIQ", style = MaterialTheme.typography.headlineMedium)
    val selected = screenState.selectedPortfolio
    if (selected == null) {
        Text("Sin cartera seleccionada", style = MaterialTheme.typography.bodyMedium)
    } else {
        DataCard("${selected.name} · ${selected.baseCurrency}") {
            if (screenState.portfolios.size > 1) {
                Text("Cartera", style = MaterialTheme.typography.labelMedium)
                ChipRow {
                    screenState.portfolios.forEach { portfolio ->
                        FilterChip(
                            selected = portfolio.id == selected.id,
                            onClick = { portfolioViewModel.selectPortfolio(portfolio) },
                            label = { Text(portfolio.name) }
                        )
                    }
                }
            }
            val active = screenState.brokerAccounts.firstOrNull { it.id == screenState.operationAccountId }
            Text(ContextText.activeAccountLine(active), style = MaterialTheme.typography.bodyMedium)
            if (screenState.brokerAccounts.size > 1) {
                Text("Cambiar de cuenta", style = MaterialTheme.typography.labelMedium)
                AccountSelectionChips(
                    accounts = screenState.brokerAccounts,
                    selectedAccountId = screenState.operationAccountId,
                    onSelect = portfolioViewModel::selectOperationAccount
                )
            }
        }
    }
    if (screenState.killSwitchActive) {
        StaleDataNotice("Interruptor de emergencia ACTIVO: se rechaza toda propuesta paper (pestaña Riesgo).")
    }
}
