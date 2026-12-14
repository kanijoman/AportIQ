package com.aportiq.app

import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.BrokerAccountMode
import com.aportiq.core.data.PortfolioEntity

@Composable
internal fun PortfolioListSection(
    portfolios: List<PortfolioEntity>,
    selectedPortfolio: PortfolioEntity?,
    onSelect: (PortfolioEntity) -> Unit
) {
    SectionTitle("Carteras")
    LazyColumn(
        Modifier.heightIn(max = 160.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(portfolios, key = { it.id }) { portfolio ->
            ListItem(
                modifier = Modifier.selectable(
                    selected = selectedPortfolio?.id == portfolio.id,
                    role = Role.RadioButton,
                    onClick = { onSelect(portfolio) }
                ),
                headlineContent = { Text(portfolio.name) },
                supportingContent = { Text("Moneda: ${portfolio.baseCurrency}") },
                trailingContent = {
                    if (selectedPortfolio?.id == portfolio.id) Text("Seleccionada")
                }
            )
        }
    }
}

@Composable
internal fun AccountSelectionChips(
    accounts: List<BrokerAccountEntity>,
    selectedAccountId: String?,
    onSelect: (String) -> Unit
) {
    ChipRow {
        accounts.forEach { account ->
            FilterChip(
                selected = selectedAccountId == account.id,
                onClick = { onSelect(account.id) },
                label = { Text(accountLabel(account)) }
            )
        }
    }
}

@Composable
internal fun PortfolioLedgerSummarySection(
    ledgerSummary: String,
    accountLedgerSummary: String,
    accounts: List<BrokerAccountEntity>,
    selectedAccountId: String?,
    onSelectAccount: (String?) -> Unit
) {
    DataCard("Estado contable") { SummaryBlock(ledgerSummary) }
    SectionTitle("Movimientos por cuenta", style = MaterialTheme.typography.titleSmall)
    ChipRow {
        FilterChip(
            selected = selectedAccountId == null,
            onClick = { onSelectAccount(null) },
            label = { Text("Todas") }
        )
        accounts.forEach { account ->
            FilterChip(
                selected = selectedAccountId == account.id,
                onClick = { onSelectAccount(account.id) },
                label = { Text(accountLabel(account)) }
            )
        }
    }
    Text(accountLedgerSummary, style = MaterialTheme.typography.bodySmall)
}

/** Account name with its mode: a paper account is never shown without its tag. */
internal fun accountLabel(account: BrokerAccountEntity): String =
    if (account.mode == BrokerAccountMode.PAPER) account.displayName + " · paper" else account.displayName

@Composable
internal fun NoPortfolioSelected() {
    Text(
        "Selecciona o crea una cartera en la pestaña Cartera.",
        style = MaterialTheme.typography.bodyMedium
    )
}

