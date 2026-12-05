package com.aportiq.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioEntity
import com.aportiq.core.data.PortfolioRepository
import java.math.BigDecimal
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import java.util.UUID
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = PortfolioRepository(PortfolioDatabase.get(this).portfolioDao())
        setContent {
            MaterialTheme {
                var name by remember { mutableStateOf("") }
                var currency by remember { mutableStateOf("EUR") }
                var portfolios by remember { mutableStateOf(emptyList<PortfolioEntity>()) }
                var selected by remember { mutableStateOf<PortfolioEntity?>(null) }
                var brokerAccounts by remember { mutableStateOf(emptyList<BrokerAccountEntity>()) }
                var selectedAccountId by remember { mutableStateOf<String?>(null) }
                var accountLedgerSummary by remember { mutableStateOf("Selecciona una cuenta para consultar sus movimientos.") }
                var eventType by remember { mutableStateOf("DEPOSIT") }
                var symbol by remember { mutableStateOf("") }
                var quantity by remember { mutableStateOf("") }
                var price by remember { mutableStateOf("") }
                var fee by remember { mutableStateOf("0") }
                var cashFlow by remember { mutableStateOf("") }
                var message by remember { mutableStateOf<String?>(null) }
                var ledgerRevision by remember { mutableIntStateOf(0) }
                var ledgerSummary by remember { mutableStateOf("Selecciona una cartera para consultar su libro.") }

                LaunchedEffect(Unit) { repository.observePortfolios().collect { portfolios = it } }
                LaunchedEffect(selected?.id, ledgerRevision) {
                    val portfolio = selected
                    if (portfolio != null) {
                        val events = repository.ledgerEvents(portfolio.id).map { row ->
                            LedgerEvent(
                                type = LedgerType.valueOf(row.type), currency = row.currency,
                                cashAmount = BigDecimal(row.cashAmount), instrumentId = row.instrumentId,
                                quantity = BigDecimal(row.quantity), unitPrice = BigDecimal(row.unitPrice),
                                fee = BigDecimal(row.fee), occurredAtEpochMillis = row.occurredAtEpochMillis,
                                id = row.id, reversesEventId = row.reversesEventId,
                                brokerAccountId = row.brokerAccountId,
                                accountAttribution = com.aportiq.core.domain.AccountAttribution.valueOf(row.accountAttribution),
                                transferId = row.transferId, reversesTransferId = row.reversesTransferId
                            )
                        }
                        val projection = LedgerProjector.projectDetailed(events)
                        val snapshot = projection.consolidated
                        val cash = snapshot.cashByCurrency.entries.joinToString { "${it.key}: ${it.value.toPlainString()}" }.ifBlank { "0" }
                        val positions = snapshot.positions.values.joinToString { "${it.instrumentId}: ${it.quantity.toPlainString()} uds. · coste medio ${it.averageCost.toPlainString()}" }.ifBlank { "Sin posiciones" }
                        val accountCash = projection.accounts.entries.joinToString("; ") { (id, accountSnapshot) ->
                            val label = brokerAccounts.firstOrNull { it.id == id }?.displayName ?: id
                            "$label: " + accountSnapshot.cashByCurrency.entries.joinToString { "${it.key} ${it.value.toPlainString()}" }
                        }.ifBlank { "Sin efectivo atribuido a cuentas" }
                        val portfolioCash = projection.cashByCurrencyAtPortfolioLevel.entries.joinToString { "${it.key} ${it.value.toPlainString()}" }.ifBlank { "0" }
                        val legacyCash = projection.cashByCurrencyLegacyUnattributed.entries.joinToString { "${it.key} ${it.value.toPlainString()}" }.ifBlank { "0" }
                        ledgerSummary = "Efectivo consolidado — $cash\nPor cuenta — $accountCash\nNivel cartera — $portfolioCash\nHistórico sin atribución — $legacyCash\nPosiciones — $positions"
                    }
                }
                LaunchedEffect(selected?.id, ledgerRevision, selectedAccountId, brokerAccounts) {
                    val portfolio = selected
                    if (portfolio != null) {
                        brokerAccounts = repository.brokerAccounts(portfolio.id)
                        val rows = selectedAccountId?.let { repository.ledgerEventsForAccount(portfolio.id, it) }
                            ?: repository.ledgerEvents(portfolio.id)
                        accountLedgerSummary = rows.takeLast(12).asReversed().joinToString("\n") { row ->
                            val accountLabel = row.brokerAccountId?.let { id ->
                                brokerAccounts.firstOrNull { it.id == id }?.displayName ?: id
                            } ?: if (row.accountAttribution == "PORTFOLIO") "Cartera" else "Histórico"
                            "${row.type} · $accountLabel · ${row.currency} ${row.cashAmount} · ${row.occurredAtEpochMillis}"
                        }.ifBlank { "No hay movimientos para este filtro." }
                    } else {
                        brokerAccounts = emptyList()
                        selectedAccountId = null
                    }
                }
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("AportIQ", style = MaterialTheme.typography.headlineMedium)
                        Text("Foundation 0.1 · Libro contable local")

                        OutlinedTextField(name, { name = it }, label = { Text("Nombre de cartera") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(currency, { currency = it.uppercase().take(3) }, label = { Text("Moneda base (ISO 4217)") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            lifecycleScope.launch {
                                runCatching { repository.createPortfolio(name, currency) }
                                    .onSuccess { name = ""; message = "Cartera creada" }
                                    .onFailure { message = it.message ?: "No se pudo crear la cartera" }
                            }
                        }, enabled = name.isNotBlank() && currency.matches(Regex("[A-Z]{3}"))) { Text("Crear cartera") }

                        Text("Carteras", style = MaterialTheme.typography.titleMedium)
                        LazyColumn(Modifier.heightIn(max = 160.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(portfolios, key = { it.id }) { portfolio ->
                                ListItem(
                                    modifier = Modifier.clickable { selected = portfolio },
                                    headlineContent = { Text(portfolio.name) },
                                    supportingContent = { Text("Moneda: ${portfolio.baseCurrency}") },
                                    trailingContent = { if (selected?.id == portfolio.id) Text("Seleccionada") }
                                )
                            }
                        }

                        if (selected != null) {
                            HorizontalDivider()
                            Text("Registrar operación · ${selected!!.name}", style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("DEPOSIT", "WITHDRAWAL", "BUY", "SELL").forEach { type ->
                                    FilterChip(selected = eventType == type, onClick = { eventType = type }, label = { Text(type) })
                                }
                            }
                            if (eventType == "BUY" || eventType == "SELL") {
                                OutlinedTextField(symbol, { symbol = it.uppercase() }, label = { Text("Símbolo") }, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(quantity, { quantity = it }, label = { Text("Cantidad") }, modifier = Modifier.weight(1f))
                                    OutlinedTextField(price, { price = it }, label = { Text("Precio unitario") }, modifier = Modifier.weight(1f))
                                }
                                OutlinedTextField(fee, { fee = it }, label = { Text("Comisión") }, modifier = Modifier.fillMaxWidth())
                            } else {
                                OutlinedTextField(cashFlow, { cashFlow = it }, label = { Text("Importe") }, modifier = Modifier.fillMaxWidth())
                            }
                            Button(onClick = {
                                lifecycleScope.launch {
                                    runCatching {
                                        val portfolio = selected ?: error("Selecciona una cartera")
                                        val zero = BigDecimal.ZERO
                                        val q = if (eventType == "BUY" || eventType == "SELL") BigDecimal(quantity) else zero
                                        val p = if (eventType == "BUY" || eventType == "SELL") BigDecimal(price) else zero
                                        val f = if (eventType == "BUY" || eventType == "SELL") BigDecimal(fee) else zero
                                        val instrument = if (eventType == "BUY" || eventType == "SELL") repository.getOrCreateInstrument(symbol, portfolio.baseCurrency) else null
                                        val cash = when (eventType) {
                                            "DEPOSIT" -> BigDecimal(cashFlow)
                                            "WITHDRAWAL" -> BigDecimal(cashFlow).negate()
                                            "BUY" -> q.multiply(p).add(f).negate()
                                            else -> q.multiply(p).subtract(f)
                                        }
                                        repository.appendEvent(LedgerEventEntity(
                                            id = UUID.randomUUID().toString(), portfolioId = portfolio.id,
                                            instrumentId = instrument?.id, type = eventType, currency = portfolio.baseCurrency,
                                            quantity = q.toPlainString(), unitPrice = p.toPlainString(),
                                            fee = f.toPlainString(), cashAmount = cash.toPlainString(),
                                            occurredAtEpochMillis = System.currentTimeMillis()
                                        ))
                                    }.onSuccess {
                                        message = "Operación registrada"
                                        ledgerRevision++
                                        symbol = ""; quantity = ""; price = ""; fee = "0"; cashFlow = ""
                                    }.onFailure { message = it.message ?: "No se pudo registrar la operación" }
                                }
                            }, enabled = selected != null) { Text("Registrar operación") }
                            Text("Estado contable", style = MaterialTheme.typography.titleSmall)
                            Text(ledgerSummary, style = MaterialTheme.typography.bodyMedium)

                            Text("Movimientos por cuenta", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = selectedAccountId == null, onClick = { selectedAccountId = null }, label = { Text("Todas") })
                                brokerAccounts.forEach { account ->
                                    FilterChip(selected = selectedAccountId == account.id, onClick = { selectedAccountId = account.id }, label = { Text(account.displayName) })
                                }
                            }
                            Text(accountLedgerSummary, style = MaterialTheme.typography.bodySmall)
                        }
                        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
        }
    }
}
