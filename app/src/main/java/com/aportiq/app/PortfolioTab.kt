package com.aportiq.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

private val CURRENCY_CODE = Regex("[A-Z]{3}")

@Composable
fun PortfolioTab(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    val selected = screenState.selectedPortfolio
    CreatePortfolioForm(portfolioViewModel)
    PortfolioListSection(
        portfolios = screenState.portfolios,
        selectedPortfolio = selected,
        onSelect = portfolioViewModel::selectPortfolio
    )
    if (selected != null) {
        HorizontalDivider()
        PortfolioAccountsSection(portfolioViewModel)
        HorizontalDivider()
        PortfolioLedgerSummarySection(
            ledgerSummary = screenState.ledgerSummary,
            accountLedgerSummary = screenState.accountLedgerSummary,
            accounts = screenState.brokerAccounts,
            selectedAccountId = screenState.selectedAccountId,
            onSelectAccount = portfolioViewModel::selectAccountFilter
        )
        DataCard("Valoración de mercado") {
            Text(screenState.marketValuationSummary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun CreatePortfolioForm(portfolioViewModel: PortfolioViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf("EUR") }
    OutlinedTextField(
        name, { name = it },
        label = { Text("Nombre de cartera") },
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        currency, { currency = it.uppercase().take(ISO_CURRENCY_LENGTH) },
        label = { Text("Moneda base (ISO 4217)") },
        modifier = Modifier.fillMaxWidth()
    )
    Button(
        onClick = {
            portfolioViewModel.createPortfolio(name, currency)
            name = ""
        },
        enabled = name.isNotBlank() && currency.matches(CURRENCY_CODE)
    ) { Text("Crear cartera") }
}

@Composable
private fun PortfolioAccountsSection(portfolioViewModel: PortfolioViewModel) {
    var accountName by rememberSaveable { mutableStateOf("") }
    var accountIsPaper by rememberSaveable { mutableStateOf(false) }

    Text("Cuentas de la cartera", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        accountName, { accountName = it },
        label = { Text("Nueva cuenta manual") },
        modifier = Modifier.fillMaxWidth()
    )
    FilterChip(
        selected = accountIsPaper,
        onClick = { accountIsPaper = !accountIsPaper },
        label = { Text("Cuenta paper (simulada, solo para órdenes paper)") }
    )
    Button(
        onClick = {
            portfolioViewModel.createBrokerAccount(accountName, accountIsPaper)
            accountName = ""
            accountIsPaper = false
        },
        enabled = accountName.isNotBlank()
    ) { Text("Añadir cuenta") }
}
