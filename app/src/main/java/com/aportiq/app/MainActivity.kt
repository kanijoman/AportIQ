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
import com.aportiq.core.domain.InstrumentReference
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ListingStatus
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
                var instruments by remember { mutableStateOf(emptyList<com.aportiq.core.data.InstrumentEntity>()) }
                var selectedInstrumentId by remember { mutableStateOf<String?>(null) }
                var listings by remember { mutableStateOf(emptyList<com.aportiq.core.data.ListingEntity>()) }
                var selectedListingId by remember { mutableStateOf<String?>(null) }
                var instrumentName by remember { mutableStateOf("") }
                var instrumentType by remember { mutableStateOf("EQUITY") }
                var listingMic by remember { mutableStateOf("") }
                var listingSymbol by remember { mutableStateOf("") }
                var listingCurrency by remember { mutableStateOf("USD") }
                var listingTimezone by remember { mutableStateOf("America/New_York") }
                var listingCalendar by remember { mutableStateOf("XNAS") }
                var quantity by remember { mutableStateOf("") }
                var price by remember { mutableStateOf("") }
                var fee by remember { mutableStateOf("0") }
                var cashFlow by remember { mutableStateOf("") }
                var cashFlowCurrency by remember { mutableStateOf("EUR") }
                var accountName by remember { mutableStateOf("") }
                var operationAccountId by remember { mutableStateOf<String?>(null) }
                var cashFlowAttribution by remember { mutableStateOf("ACCOUNT") }
                var transferSourceAccountId by remember { mutableStateOf<String?>(null) }
                var transferTargetAccountId by remember { mutableStateOf<String?>(null) }
                var transferAmount by remember { mutableStateOf("") }
                var correctableTransfers by remember { mutableStateOf(emptyList<Pair<LedgerEventEntity, LedgerEventEntity>>()) }
                var transferPendingCorrection by remember { mutableStateOf<Pair<LedgerEventEntity, LedgerEventEntity>?>(null) }
                var showCorrectionConfirmation by remember { mutableStateOf(false) }
                var message by remember { mutableStateOf<String?>(null) }
                var ledgerRevision by remember { mutableIntStateOf(0) }
                var ledgerSummary by remember { mutableStateOf("Selecciona una cartera para consultar su libro.") }

                LaunchedEffect(Unit) {
                    repository.observePortfolios().collect { portfolios = it }
                }
                LaunchedEffect(Unit) {
                    instruments = repository.instruments()
                }
                LaunchedEffect(selectedInstrumentId) {
                    val instrumentId = selectedInstrumentId
                    listings = if (instrumentId == null) emptyList() else repository.listingsForInstrument(instrumentId)
                    selectedListingId = selectedListingId?.takeIf { id -> listings.any { it.id == id } }
                }
                LaunchedEffect(selected?.id) {
                    val portfolio = selected
                    if (portfolio != null) {
                        cashFlowCurrency = portfolio.baseCurrency
                        val manualId = repository.ensureManualBrokerAccount(portfolio.id)
                        selectedAccountId = null
                        brokerAccounts = repository.brokerAccounts(portfolio.id)
                        operationAccountId = operationAccountId?.takeIf { id -> brokerAccounts.any { it.id == id } } ?: manualId
                        transferSourceAccountId = operationAccountId
                        transferTargetAccountId = brokerAccounts.firstOrNull { it.id != operationAccountId }?.id
                    } else {
                        brokerAccounts = emptyList()
                        operationAccountId = null
                        transferSourceAccountId = null
                        transferTargetAccountId = null
                    }
                }
                LaunchedEffect(selected?.id, ledgerRevision, brokerAccounts) {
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
                                transferId = row.transferId, reversesTransferId = row.reversesTransferId,
                                listingId = row.listingId
                            )
                        }
                        val projection = LedgerProjector.projectDetailed(events)
                        val snapshot = projection.consolidated
                        val cash = snapshot.cashByCurrency.entries.joinToString { "${it.key}: ${it.value.toPlainString()}" }.ifBlank { "0" }
                        val positions = snapshot.positions.values.joinToString { position ->
                            "${position.instrumentId} · ${position.listingId ?: "histórico sin listing"} · ${position.currency}: ${position.quantity.toPlainString()} uds. · coste medio ${position.averageCost.toPlainString()}"
                        }.ifBlank { "Sin posiciones" }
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
                        val allRows = repository.ledgerEvents(portfolio.id)
                        val correctedTransferIds = allRows.mapNotNull { it.reversesTransferId }.toSet()
                        correctableTransfers = allRows.asSequence()
                            .filter {
                                (it.type == "TRANSFER_OUT" || it.type == "TRANSFER_IN") &&
                                    it.reversesTransferId == null
                            }
                            .groupBy { it.transferId }
                            .values
                            .filter { legs -> legs.size == 2 && legs.any { it.type == "TRANSFER_IN" } }
                            .mapNotNull { legs ->
                                val transferId = legs.first().transferId ?: return@mapNotNull null
                                if (transferId in correctedTransferIds) null
                                else Pair(legs.single { it.type == "TRANSFER_OUT" }, legs.single { it.type == "TRANSFER_IN" })
                            }
                            .sortedByDescending { maxOf(it.first.occurredAtEpochMillis, it.second.occurredAtEpochMillis) }
                            .toList()
                        val rows = selectedAccountId?.let { repository.ledgerEventsForAccount(portfolio.id, it) } ?: allRows
                        accountLedgerSummary = rows.takeLast(12).asReversed().joinToString("\n") { row ->
                            val accountLabel = row.brokerAccountId?.let { id ->
                                brokerAccounts.firstOrNull { it.id == id }?.displayName ?: id
                            } ?: if (row.accountAttribution == "PORTFOLIO") "Cartera" else "Histórico"
                            val transferLabel = row.transferId?.let { " · transferencia ${it.take(8)}" } ?: ""
                            val correctionLabel = row.reversesTransferId?.let { " · corrige ${it.take(8)}" } ?: ""
                            val correctionStatus = if (row.transferId != null && allRows.any { it.reversesTransferId == row.transferId }) " · corregida" else ""
                            "${row.type} · $accountLabel · ${row.currency} ${row.cashAmount}$transferLabel$correctionLabel$correctionStatus · ${row.occurredAtEpochMillis}"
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
                                    modifier = Modifier.clickable { selectedAccountId = null; selected = portfolio },
                                    headlineContent = { Text(portfolio.name) },
                                    supportingContent = { Text("Moneda: ${portfolio.baseCurrency}") },
                                    trailingContent = { if (selected?.id == portfolio.id) Text("Seleccionada") }
                                )
                            }
                        }

                        if (selected != null) {
                            HorizontalDivider()
                            Text("Cuentas de la cartera", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(accountName, { accountName = it }, label = { Text("Nueva cuenta manual") }, modifier = Modifier.fillMaxWidth())
                            Button(onClick = {
                                lifecycleScope.launch {
                                    runCatching { repository.createManualBrokerAccount(selected!!.id, accountName) }
                                        .onSuccess { account ->
                                            accountName = ""
                                            brokerAccounts = repository.brokerAccounts(selected!!.id)
                                            operationAccountId = account.id
                                            transferTargetAccountId = transferTargetAccountId?.takeIf { id -> id != account.id && brokerAccounts.any { it.id == id } }
                                                ?: brokerAccounts.firstOrNull { it.id != transferSourceAccountId }?.id
                                            message = "Cuenta ${account.displayName} creada"
                                        }
                                        .onFailure { message = it.message ?: "No se pudo crear la cuenta" }
                                }
                            }, enabled = accountName.isNotBlank()) { Text("Añadir cuenta") }

                            HorizontalDivider()
                            Text("Instrumentos y mercados", style = MaterialTheme.typography.titleMedium)
                            Text("Selecciona un instrumento económico y, después, su listing concreto. La moneda de la cartera no determina la moneda de negociación.")
                            FilterChip(
                                selected = selectedInstrumentId == null,
                                onClick = {
                                    selectedInstrumentId = null
                                    selectedListingId = null
                                },
                                label = { Text("Nuevo instrumento") }
                            )
                            instruments.forEach { instrument ->
                                FilterChip(
                                    selected = selectedInstrumentId == instrument.id,
                                    onClick = {
                                        selectedInstrumentId = instrument.id
                                        selectedListingId = null
                                    },
                                    label = { Text("${instrument.name} · ${instrument.symbol}") }
                                )
                            }
                            if (selectedInstrumentId != null) {
                                Text("Listings disponibles")
                                listings.forEach { listing ->
                                    val validFrom = listing.validFromEpochMillis
                                    val validTo = listing.validToEpochMillis
                                    val now = System.currentTimeMillis()
                                    val isSelectable = listing.status == ListingStatus.ACTIVE.name &&
                                        (validFrom == null || now >= validFrom) &&
                                        (validTo == null || now <= validTo)
                                    FilterChip(
                                        selected = selectedListingId == listing.id,
                                        onClick = { selectedListingId = listing.id },
                                        enabled = isSelectable,
                                        label = { Text("${listing.localSymbol} · ${listing.mic} · ${listing.tradingCurrency} · ${listing.status}") }
                                    )
                                }
                            }
                            Text(if (selectedInstrumentId == null) "Crear instrumento y primer listing" else "Añadir otro listing")
                            if (selectedInstrumentId == null) {
                                OutlinedTextField(instrumentName, { instrumentName = it }, label = { Text("Nombre del instrumento") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(instrumentType, { instrumentType = it.uppercase() }, label = { Text("Tipo (EQUITY, ETC...)") }, modifier = Modifier.fillMaxWidth())
                            }
                            OutlinedTextField(listingSymbol, { listingSymbol = it.uppercase() }, label = { Text("Símbolo local") }, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(listingMic, { listingMic = it.uppercase().take(4) }, label = { Text("MIC") }, modifier = Modifier.weight(1f))
                                OutlinedTextField(listingCurrency, { listingCurrency = it.uppercase().take(3) }, label = { Text("Divisa") }, modifier = Modifier.weight(1f))
                            }
                            OutlinedTextField(listingTimezone, { listingTimezone = it }, label = { Text("Zona horaria IANA") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(listingCalendar, { listingCalendar = it.uppercase() }, label = { Text("Calendario de mercado") }, modifier = Modifier.fillMaxWidth())
                            Button(
                                onClick = {
                                    lifecycleScope.launch {
                                        runCatching {
                                            val currentInstruments = repository.instruments()
                                            val instrumentEntity = selectedInstrumentId?.let { id ->
                                                currentInstruments.firstOrNull { it.id == id } ?: error("Instrumento no encontrado")
                                            }
                                            val instrument = if (instrumentEntity == null) {
                                                InstrumentReference(
                                                    id = UUID.randomUUID().toString(),
                                                    name = instrumentName.trim(),
                                                    instrumentType = instrumentType.trim()
                                                )
                                            } else {
                                                InstrumentReference(
                                                    id = instrumentEntity.id,
                                                    name = instrumentEntity.name,
                                                    instrumentType = instrumentEntity.assetType
                                                )
                                            }
                                            val listing = Listing(
                                                id = UUID.randomUUID().toString(),
                                                instrumentId = instrument.id,
                                                mic = listingMic.trim().uppercase(),
                                                localSymbol = listingSymbol.trim().uppercase(),
                                                tradingCurrency = listingCurrency.trim().uppercase(),
                                                timezone = listingTimezone.trim(),
                                                calendarId = listingCalendar.trim().uppercase(),
                                                status = ListingStatus.ACTIVE
                                            )
                                            if (instrumentEntity == null) {
                                                repository.createInstrumentWithListing(instrument, listing)
                                            } else {
                                                repository.registerListing(listing)
                                            }
                                            instruments = repository.instruments()
                                            listings = repository.listingsForInstrument(instrument.id)
                                            selectedInstrumentId = instrument.id
                                            selectedListingId = listing.id
                                            message = "Listing ${listing.localSymbol} registrado"
                                        }.onFailure { message = it.message ?: "No se pudo registrar el listing" }
                                    }
                                },
                                enabled = listingSymbol.isNotBlank() &&
                                    listingMic.matches(Regex("[A-Z0-9]{4}")) &&
                                    listingCurrency.matches(Regex("[A-Z]{3}")) &&
                                    listingTimezone.isNotBlank() && listingCalendar.isNotBlank() &&
                                    (selectedInstrumentId != null || instrumentName.isNotBlank() && instrumentType.isNotBlank())
                            ) { Text(if (selectedInstrumentId == null) "Crear instrumento y listing" else "Añadir listing") }

                            Text("Registrar operación · ${selected!!.name}", style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("DEPOSIT", "WITHDRAWAL", "BUY", "SELL", "TRANSFER").forEach { type ->
                                    FilterChip(selected = eventType == type, onClick = { eventType = type }, label = { Text(type) })
                                }
                            }
                            if (eventType == "TRANSFER") {
                                Text("Cuenta de origen")
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    brokerAccounts.forEach { account ->
                                        FilterChip(
                                            selected = transferSourceAccountId == account.id,
                                            onClick = {
                                                transferSourceAccountId = account.id
                                                if (transferTargetAccountId == account.id) {
                                                    transferTargetAccountId = brokerAccounts.firstOrNull { it.id != account.id }?.id
                                                }
                                            },
                                            label = { Text(account.displayName) }
                                        )
                                    }
                                }
                                Text("Cuenta de destino")
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    brokerAccounts.filter { it.id != transferSourceAccountId }.forEach { account ->
                                        FilterChip(
                                            selected = transferTargetAccountId == account.id,
                                            onClick = { transferTargetAccountId = account.id },
                                            label = { Text(account.displayName) }
                                        )
                                    }
                                }
                                OutlinedTextField(cashFlowCurrency, { cashFlowCurrency = it.uppercase().take(3) }, label = { Text("Divisa de la transferencia (ISO 4217)") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(transferAmount, { transferAmount = it }, label = { Text("Importe en $cashFlowCurrency") }, modifier = Modifier.fillMaxWidth())
                            } else {
                                if (eventType == "BUY" || eventType == "SELL") {
                                    Text("Cuenta de ejecución")
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        brokerAccounts.forEach { account ->
                                            FilterChip(selected = operationAccountId == account.id, onClick = { operationAccountId = account.id }, label = { Text(account.displayName) })
                                        }
                                    }
                                    val chosenListing = listings.firstOrNull { it.id == selectedListingId }
                                    Text(
                                        chosenListing?.let { "${it.localSymbol} · ${it.mic} · ${it.tradingCurrency}" }
                                            ?: "Selecciona un listing para registrar la operación"
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(quantity, { quantity = it }, label = { Text("Cantidad") }, modifier = Modifier.weight(1f))
                                        OutlinedTextField(price, { price = it }, label = { Text("Precio unitario") }, modifier = Modifier.weight(1f))
                                    }
                                    OutlinedTextField(fee, { fee = it }, label = { Text("Comisión") }, modifier = Modifier.fillMaxWidth())
                                } else {
                                    Text("Atribución del movimiento")
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilterChip(selected = cashFlowAttribution == "ACCOUNT", onClick = { cashFlowAttribution = "ACCOUNT" }, label = { Text("Cuenta") })
                                        FilterChip(selected = cashFlowAttribution == "PORTFOLIO", onClick = { cashFlowAttribution = "PORTFOLIO" }, label = { Text("Cartera") })
                                    }
                                    if (cashFlowAttribution == "ACCOUNT") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            brokerAccounts.forEach { account ->
                                                FilterChip(selected = operationAccountId == account.id, onClick = { operationAccountId = account.id }, label = { Text(account.displayName) })
                                            }
                                        }
                                    }
                                    OutlinedTextField(cashFlowCurrency, { cashFlowCurrency = it.uppercase().take(3) }, label = { Text("Divisa del efectivo (ISO 4217)") }, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(cashFlow, { cashFlow = it }, label = { Text("Importe en $cashFlowCurrency") }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            Button(onClick = {
                                lifecycleScope.launch {
                                    runCatching {
                                        val portfolio = selected ?: error("Selecciona una cartera")
                                        val zero = BigDecimal.ZERO
                                        if (eventType == "TRANSFER") {
                                            val sourceId = transferSourceAccountId ?: error("Selecciona la cuenta de origen")
                                            val targetId = transferTargetAccountId ?: error("Selecciona la cuenta de destino")
                                            require(sourceId != targetId) { "Las cuentas de origen y destino deben ser distintas" }
                                            require(brokerAccounts.any { it.id == sourceId } && brokerAccounts.any { it.id == targetId }) {
                                                "Ambas cuentas deben estar vinculadas a la cartera"
                                            }
                                            val amount = BigDecimal(transferAmount)
                                            require(amount.signum() > 0) { "El importe de la transferencia debe ser positivo" }
                                            val now = System.currentTimeMillis()
                                            val transferId = UUID.randomUUID().toString()
                                            repository.appendTransfer(
                                                LedgerEventEntity(
                                                    id = UUID.randomUUID().toString(), portfolioId = portfolio.id,
                                                    instrumentId = null, type = "TRANSFER_OUT", currency = cashFlowCurrency,
                                                    quantity = "0", unitPrice = "0", fee = "0", cashAmount = amount.negate().toPlainString(),
                                                    occurredAtEpochMillis = now, brokerAccountId = sourceId,
                                                    accountAttribution = "ACCOUNT", transferId = transferId
                                                ),
                                                LedgerEventEntity(
                                                    id = UUID.randomUUID().toString(), portfolioId = portfolio.id,
                                                    instrumentId = null, type = "TRANSFER_IN", currency = cashFlowCurrency,
                                                    quantity = "0", unitPrice = "0", fee = "0", cashAmount = amount.toPlainString(),
                                                    occurredAtEpochMillis = now, brokerAccountId = targetId,
                                                    accountAttribution = "ACCOUNT", transferId = transferId
                                                )
                                            )
                                        } else {
                                            val isTrade = eventType == "BUY" || eventType == "SELL"
                                            val attribution = if (isTrade) "ACCOUNT" else cashFlowAttribution
                                            val accountId = if (attribution == "ACCOUNT") {
                                                operationAccountId?.takeIf { id -> brokerAccounts.any { it.id == id } }
                                                    ?: error("Selecciona una cuenta vinculada a la cartera")
                                            } else null
                                            val q = if (isTrade) BigDecimal(quantity) else zero
                                            val p = if (isTrade) BigDecimal(price) else zero
                                            val f = if (isTrade) BigDecimal(fee) else zero
                                            val chosenListing = if (isTrade) {
                                                listings.firstOrNull { it.id == selectedListingId }
                                                    ?: error("Selecciona un listing activo para la operación")
                                            } else null
                                            val instrument = if (isTrade) {
                                                instruments.firstOrNull { it.id == selectedInstrumentId }
                                                    ?: error("Selecciona un instrumento")
                                            } else null
                                            val cash = when (eventType) {
                                                "DEPOSIT" -> BigDecimal(cashFlow).also { require(it.signum() > 0) { "La aportación debe ser positiva" } }
                                                "WITHDRAWAL" -> BigDecimal(cashFlow).also { require(it.signum() > 0) { "La retirada debe ser positiva" } }.negate()
                                                "BUY" -> q.multiply(p).add(f).negate()
                                                "SELL" -> q.multiply(p).subtract(f)
                                                else -> error("Tipo de operación no soportado")
                                            }
                                            repository.appendEvent(LedgerEventEntity(
                                                id = UUID.randomUUID().toString(), portfolioId = portfolio.id,
                                                instrumentId = instrument?.id, type = eventType,
                                                currency = chosenListing?.tradingCurrency
                                                    ?: if (eventType == "DEPOSIT" || eventType == "WITHDRAWAL") cashFlowCurrency
                                                    else portfolio.baseCurrency,
                                                quantity = q.toPlainString(), unitPrice = p.toPlainString(),
                                                fee = f.toPlainString(), cashAmount = cash.toPlainString(),
                                                occurredAtEpochMillis = System.currentTimeMillis(),
                                                brokerAccountId = accountId, accountAttribution = attribution,
                                                listingId = chosenListing?.id
                                            ))
                                        }
                                    }.onSuccess {
                                        message = if (eventType == "TRANSFER") "Transferencia registrada" else "Operación registrada"
                                        ledgerRevision++
                                        quantity = ""; price = ""; fee = "0"; cashFlow = ""; transferAmount = ""
                                    }.onFailure { message = it.message ?: "No se pudo registrar la operación" }
                                }
                            }, enabled = selected != null &&
                                (eventType != "TRANSFER" || brokerAccounts.size >= 2) &&
                                ((eventType != "BUY" && eventType != "SELL") || selectedListingId != null)) {
                                Text(if (eventType == "TRANSFER") "Transferir entre cuentas" else "Registrar operación")
                            }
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
                            correctableTransfers.forEach { (originalOut, originalIn) ->
                                val sourceName = brokerAccounts.firstOrNull { it.id == originalOut.brokerAccountId }?.displayName ?: "origen"
                                val targetName = brokerAccounts.firstOrNull { it.id == originalIn.brokerAccountId }?.displayName ?: "destino"
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Transferencia ${originalOut.transferId?.take(8)}: $sourceName → $targetName · ${originalOut.currency} ${BigDecimal(originalOut.cashAmount).abs()}")
                                    TextButton(onClick = {
                                        transferPendingCorrection = Pair(originalOut, originalIn)
                                        showCorrectionConfirmation = true
                                    }) { Text("Corregir") }
                                }
                            }
                            if (showCorrectionConfirmation) {
                                AlertDialog(
                                    onDismissRequest = { showCorrectionConfirmation = false },
                                    title = { Text("Corregir transferencia") },
                                    text = {
                                        Text("Se registrará una nueva transferencia inversa y vinculada a la original. La corrección solo se aceptará si la cuenta receptora conserva efectivo suficiente. El historial original no se borrará.")
                                    },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            val portfolio = selected
                                            val transferId = transferPendingCorrection?.first?.transferId
                                            showCorrectionConfirmation = false
                                            transferPendingCorrection = null
                                            if (portfolio != null && transferId != null) {
                                                lifecycleScope.launch {
                                                    runCatching { repository.correctTransfer(portfolio.id, transferId) }
                                                        .onSuccess {
                                                            message = "Corrección de transferencia registrada"
                                                            ledgerRevision++
                                                        }
                                                        .onFailure {
                                                            message = it.message ?: "No se pudo corregir la transferencia"
                                                        }
                                                }
                                            }
                                        }) { Text("Confirmar corrección") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showCorrectionConfirmation = false }) { Text("Cancelar") }
                                    }
                                )
                            }
                        }
                        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
        }
    }
}
