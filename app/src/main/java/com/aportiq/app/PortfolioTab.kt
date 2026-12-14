package com.aportiq.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

private val CURRENCY_CODE = Regex("[A-Z]{3}")

@Composable
fun PortfolioTab(
    portfolioViewModel: PortfolioViewModel,
    screenState: PortfolioScreenState,
    onGoToOperations: () -> Unit = {}
) {
    val selected = screenState.selectedPortfolio
    val loading = selected != null && screenState.ledgerSummary.startsWith("Cargando")
    if (!loading) {
        FirstUseGuide.of(screenState.portfolios.size, screenState.hasLedgerEvents)?.let {
            FirstUseCard(it, onGoToOperations)
        }
    }
    if (selected != null) {
        DataCard("Resumen · ${selected.name}") {
            SummaryBlock(screenState.ledgerSummary)
            SummaryBlock(screenState.marketValuationSummary)
        }
    }
    PortfolioListSection(
        portfolios = screenState.portfolios,
        selectedPortfolio = selected,
        onSelect = portfolioViewModel::selectPortfolio
    )
    Collapsible("Nueva cartera", startOpen = screenState.portfolios.isEmpty()) {
        CreatePortfolioForm(portfolioViewModel)
    }
    if (selected != null) {
        Collapsible("Cuentas de la cartera (añadir cuenta manual o paper)", startOpen = false) {
            PortfolioAccountsSection(portfolioViewModel)
        }
        PortfolioLedgerSummarySection(
            accountLedgerSummary = screenState.accountLedgerSummary,
            accounts = screenState.brokerAccounts,
            selectedAccountId = screenState.selectedAccountId,
            onSelectAccount = portfolioViewModel::selectAccountFilter
        )
    }
}

@Composable
private fun FirstUseCard(guide: FirstUseGuide, onGoToOperations: () -> Unit) {
    DataCard("Empieza por aquí") {
        guide.steps.forEachIndexed { index, step ->
            Text(
                (if (step.done) "✓ " else "${index + 1}. ") + step.text,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        if (guide.current == FirstUseGuide.Step.FIRST_DEPOSIT) {
            Button(onClick = onGoToOperations) { Text("Ir a Operaciones") }
        }
    }
}

/** A titled section that starts folded once it is no longer needed every visit. */
@Composable
private fun Collapsible(title: String, startOpen: Boolean, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    TextButton(onClick = { open = !open }) { Text(if (open) "▾ $title" else "▸ $title") }
    if (open) content()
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

    SectionTitle("Cuentas de la cartera")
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
