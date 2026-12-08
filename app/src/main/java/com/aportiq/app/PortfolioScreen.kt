package com.aportiq.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.PortfolioEntity
import com.aportiq.core.domain.AssetClass
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.ListingStatus
import com.aportiq.core.domain.MarketSessionOverrideType
import java.math.BigDecimal

@Composable
fun PortfolioScreen(portfolioViewModel: PortfolioViewModel) {
            val commandState by portfolioViewModel.commandState.collectAsState()
            val screenState by portfolioViewModel.screenState.collectAsState()
            MaterialTheme {
                var name by remember { mutableStateOf("") }
                var eodhdToken by remember { mutableStateOf("") }
                var eodhdProviderSymbol by remember { mutableStateOf("") }
                var eodhdProviderExchange by remember { mutableStateOf("") }
                var overrideExchange by remember { mutableStateOf("") }
                var overrideSessionDate by remember { mutableStateOf("") }
                var overrideAnnouncedAt by remember { mutableStateOf("") }
                var overrideType by remember { mutableStateOf(MarketSessionOverrideType.FULL_CLOSURE) }
                var overrideCloseTime by remember { mutableStateOf("") }
                var overrideBulletinUrl by remember { mutableStateOf("") }
                var overrideDecreeUrl by remember { mutableStateOf("") }
                var currency by remember { mutableStateOf("EUR") }
                val portfolios = screenState.portfolios
                val selected = screenState.selectedPortfolio
                val brokerAccounts = screenState.brokerAccounts
                val instruments = screenState.instruments
                val listings = screenState.listings
                val correctableTransfers = screenState.correctableTransfers
                val ledgerSummary = screenState.ledgerSummary
                val accountLedgerSummary = screenState.accountLedgerSummary
                var eventType by remember { mutableStateOf("DEPOSIT") }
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
                var cashFlowAttribution by remember { mutableStateOf("ACCOUNT") }
                var transferAmount by remember { mutableStateOf("") }
                var transferPendingCorrection by remember { mutableStateOf<Pair<LedgerEventEntity, LedgerEventEntity>?>(null) }
                var showCorrectionConfirmation by remember { mutableStateOf(false) }
                var paperSide by remember { mutableStateOf(BrokerOrderSide.BUY) }
                var paperOrderType by remember { mutableStateOf(BrokerOrderType.MARKET) }
                var paperQuantity by remember { mutableStateOf("") }
                var paperLimitPrice by remember { mutableStateOf("") }
                var paperMaxQuoteAgeMinutes by remember { mutableStateOf(screenState.paperMaxQuoteAgeMinutes) }
                var paperSlippageBps by remember { mutableStateOf(screenState.paperSlippageBps) }
                var paperFixedFee by remember { mutableStateOf(screenState.paperFixedFee) }
                var paperProportionalFeeRate by remember { mutableStateOf(screenState.paperProportionalFeeRate) }

                val selectedInstrumentId = screenState.selectedInstrumentId
                val selectedListingId = screenState.selectedListingId
                val operationAccountId = screenState.operationAccountId
                val transferSourceAccountId = screenState.transferSourceAccountId
                val transferTargetAccountId = screenState.transferTargetAccountId

                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PortfolioHeader()

                        OutlinedTextField(name, { name = it }, label = { Text("Nombre de cartera") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(currency, { currency = it.uppercase().take(3) }, label = { Text("Moneda base (ISO 4217)") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            portfolioViewModel.createPortfolio(name, currency)
                            name = ""
                        }, enabled = name.isNotBlank() && currency.matches(Regex("[A-Z]{3}"))) { Text("Crear cartera") }

                        PortfolioListSection(
                            portfolios = portfolios,
                            selectedPortfolio = selected,
                            onSelect = { portfolio ->
                                cashFlowCurrency = portfolio.baseCurrency
                                portfolioViewModel.selectPortfolio(portfolio)
                            }
                        )

                        if (selected != null) {
                            HorizontalDivider()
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
                                ) {
                                    Text(if (screenState.eodhdSyncInProgress) "Sincronizando…" else "Sincronizar cierres EOD")
                                }
                            }
                            Text(screenState.marketDataStatus, style = MaterialTheme.typography.bodySmall)

                            HorizontalDivider()
                            Text("Paper trading · propuestas supervisadas", style = MaterialTheme.typography.titleMedium)
                            Text("Simulación local sin conexión a broker real. Toda propuesta requiere aprobación explícita; aprobarla no la envía automáticamente.")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = portfolioViewModel::refreshPaperQuote,
                                    enabled = screenState.eodhdTokenConfigured &&
                                        selectedListingId != null &&
                                        !screenState.paperQuoteInProgress &&
                                        !screenState.paperExecutionInProgress
                                ) {
                                    Text(if (screenState.paperQuoteInProgress) "Consultando bid/ask…" else "Consultar bid/ask retrasado")
                                }
                            }
                            Text(screenState.paperQuoteSummary, style = MaterialTheme.typography.bodySmall)
                            Text("Supuestos de ejecución paper", style = MaterialTheme.typography.titleSmall)
                            OutlinedTextField(
                                value = paperMaxQuoteAgeMinutes,
                                onValueChange = { paperMaxQuoteAgeMinutes = it },
                                label = { Text("Antigüedad máxima de cotización (min)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = paperSlippageBps,
                                onValueChange = { paperSlippageBps = it },
                                label = { Text("Slippage adverso (bps)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = paperFixedFee,
                                onValueChange = { paperFixedFee = it },
                                label = { Text("Comisión fija por fill (USD; 0 permitido)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = paperProportionalFeeRate,
                                onValueChange = { paperProportionalFeeRate = it },
                                label = { Text("Comisión proporcional (decimal; 0.001 = 0,1%)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    portfolioViewModel.savePaperExecutionPolicy(
                                        paperMaxQuoteAgeMinutes,
                                        paperSlippageBps,
                                        paperFixedFee,
                                        paperProportionalFeeRate
                                    )
                                },
                                enabled = !screenState.paperExecutionInProgress &&
                                    paperMaxQuoteAgeMinutes.isNotBlank() &&
                                    paperSlippageBps.isNotBlank() &&
                                    paperFixedFee.isNotBlank() &&
                                    paperProportionalFeeRate.isNotBlank()
                            ) { Text("Guardar supuestos paper") }
                            Text(screenState.paperPolicySummary, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "La aprobación queda ligada a esta cotización y a estos costes. Si cambian antes de ejecutar, el lote se bloquea y exige una nueva aprobación.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                BrokerOrderSide.entries.forEach { side ->
                                    FilterChip(selected = paperSide == side, onClick = { paperSide = side }, label = { Text(side.name) })
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(BrokerOrderType.MARKET, BrokerOrderType.LIMIT).forEach { type ->
                                    FilterChip(
                                        selected = paperOrderType == type,
                                        onClick = {
                                            paperOrderType = type
                                            if (type == BrokerOrderType.MARKET) paperLimitPrice = ""
                                        },
                                        label = { Text(type.name) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = paperQuantity,
                                onValueChange = { paperQuantity = it },
                                label = { Text("Cantidad simulada") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (paperOrderType == BrokerOrderType.LIMIT) {
                                OutlinedTextField(
                                    value = paperLimitPrice,
                                    onValueChange = { paperLimitPrice = it },
                                    label = { Text("Precio límite en la divisa del listing") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Text(
                                screenState.listings.firstOrNull { it.id == selectedListingId }?.let {
                                    "Instrumento: ${it.localSymbol} · ${it.tradingCurrency}"
                                } ?: "Selecciona un instrumento y un listing para preparar la propuesta."
                            )
                            Button(
                                onClick = {
                                    portfolioViewModel.createPaperProposal(
                                        side = paperSide,
                                        orderType = paperOrderType,
                                        quantityText = paperQuantity,
                                        limitPriceText = paperLimitPrice.takeIf { paperOrderType == BrokerOrderType.LIMIT }
                                    )
                                    paperQuantity = ""
                                    paperLimitPrice = ""
                                },
                                enabled = operationAccountId != null && selectedInstrumentId != null &&
                                    selectedListingId != null &&
                                    runCatching { BigDecimal(paperQuantity).signum() > 0 }.getOrDefault(false) &&
                                    (paperOrderType != BrokerOrderType.LIMIT ||
                                        runCatching { BigDecimal(paperLimitPrice).signum() > 0 }.getOrDefault(false))
                            ) { Text("Crear propuesta paper") }

                            Text("Cola de propuestas", style = MaterialTheme.typography.titleSmall)
                            if (screenState.paperProposals.isEmpty()) Text("No hay propuestas para esta cartera.")
                            screenState.paperProposals.forEach { proposal ->
                                val request = runCatching {
                                    PaperBrokerStateCodec.decodeRequestPayload(proposal.requestPayload)
                                }.getOrNull()
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            request?.let { "${it.side} · ${it.orderType} · ${it.quantity} · ${it.currency}" }
                                                ?: "Propuesta ${proposal.id.take(8)}"
                                        )
                                        Text("Estado: ${proposal.status} · Cuenta: ${proposal.brokerAccountId}")
                                        Text("Creada: ${proposal.createdAtEpochMillis}")
                                        val canRenewQuoteApproval = proposal.status == "APPROVED" &&
                                            screenState.paperOrders.none { it.proposalId == proposal.id }
                                        if (proposal.status == "PENDING" || canRenewQuoteApproval) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = { portfolioViewModel.approvePaperProposal(proposal.id) },
                                                    enabled = screenState.paperPolicyConfigured &&
                                                        !screenState.paperExecutionInProgress &&
                                                        screenState.paperQuoteListingId == proposal.listingId &&
                                                        operationAccountId == proposal.brokerAccountId
                                                ) {
                                                    Text(if (proposal.status == "PENDING") "Aprobar" else "Reaprobar cotización")
                                                }
                                                if (proposal.status == "PENDING") {
                                                    OutlinedButton(
                                                        onClick = { portfolioViewModel.rejectPaperProposal(proposal.id) },
                                                        enabled = !screenState.paperExecutionInProgress
                                                    ) { Text("Rechazar") }
                                                }
                                            }
                                        } else {
                                            Text("Decisión: ${proposal.decidedBy ?: "—"} · ${proposal.decidedAtEpochMillis ?: "—"}")
                                            proposal.decisionNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                }
                            }
                            Button(
                                onClick = portfolioViewModel::executeApprovedPaperProposals,
                                enabled = screenState.paperPolicyConfigured &&
                                    screenState.eodhdTokenConfigured &&
                                    !screenState.paperExecutionInProgress &&
                                    operationAccountId != null &&
                                    screenState.paperProposals.any { proposal ->
                                        proposal.status == "APPROVED" &&
                                            proposal.brokerAccountId == operationAccountId &&
                                            screenState.paperOrders.none { it.proposalId == proposal.id }
                                    }
                            ) {
                                Text(if (screenState.paperExecutionInProgress) "Ejecutando paper…" else "Ejecutar propuestas aprobadas")
                            }
                            Text(screenState.paperExecutionSummary, style = MaterialTheme.typography.bodySmall)
                            Button(
                                onClick = portfolioViewModel::processPendingPaperOrders,
                                enabled = screenState.paperPolicyConfigured &&
                                    screenState.eodhdTokenConfigured &&
                                    !screenState.paperExecutionInProgress &&
                                    operationAccountId != null &&
                                    screenState.paperOrders.any {
                                        it.brokerAccountId == operationAccountId &&
                                            it.status in setOf("ACCEPTED", "PARTIALLY_FILLED")
                                    }
                            ) { Text("Actualizar cotizaciones y procesar pendientes") }
                            Text("Órdenes y ejecuciones persistidas", style = MaterialTheme.typography.titleSmall)
                            screenState.paperOrders.forEach { order ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Orden ${order.id.take(8)} · ${order.status} · cuenta ${order.brokerAccountId}")
                                    if (order.brokerAccountId == operationAccountId &&
                                        order.status in setOf("ACCEPTED", "PARTIALLY_FILLED")
                                    ) {
                                        OutlinedButton(
                                            onClick = { portfolioViewModel.cancelPaperOrder(order.id) },
                                            enabled = !screenState.paperExecutionInProgress
                                        ) { Text("Cancelar") }
                                    }
                                }
                            }
                            screenState.paperExecutions.forEach { fill ->
                                Text("Fill ${fill.executionId.take(8)} · ${fill.side} · ${fill.quantity} × ${fill.price} ${fill.currency} · comisión ${fill.fee}")
                            }
                            Text(
                                "Solo se ejecutan propuestas aprobadas con la misma cotización y política de costes; los límites pendientes requieren actualizar cotizaciones antes de procesarse.",
                                style = MaterialTheme.typography.bodySmall
                            )

                            Text("Cuentas de la cartera", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(accountName, { accountName = it }, label = { Text("Nueva cuenta manual") }, modifier = Modifier.fillMaxWidth())
                            Button(onClick = {
                                portfolioViewModel.createBrokerAccount(accountName)
                                accountName = ""
                            }, enabled = accountName.isNotBlank()) { Text("Añadir cuenta") }

                            HorizontalDivider()
                            Text("Instrumentos y mercados", style = MaterialTheme.typography.titleMedium)
                            Text("Selecciona un instrumento económico y, después, su listing concreto. La moneda de la cartera no determina la moneda de negociación.")
                            FilterChip(
                                selected = selectedInstrumentId == null,
                                onClick = {
                                    portfolioViewModel.selectInstrument(null)
                                },
                                label = { Text("Nuevo instrumento") }
                            )
                            instruments.forEach { instrument ->
                                FilterChip(
                                    selected = selectedInstrumentId == instrument.id,
                                    onClick = {
                                        portfolioViewModel.selectInstrument(instrument.id)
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
                                        onClick = { portfolioViewModel.selectListing(listing.id) },
                                        enabled = isSelectable,
                                        label = { Text("${listing.localSymbol} · ${listing.mic} · ${listing.tradingCurrency} · ${listing.status}") }
                                    )
                                }
                            }
                            if (selectedInstrumentId != null) {
                                HorizontalDivider()
                                Text("Clasificación de riesgo", style = MaterialTheme.typography.titleSmall)
                                Text("La clasificación requiere confirmación explícita. No se infiere del ticker, del proveedor ni del campo histórico assetType.")
                                Text(screenState.assetClassificationSummary, style = MaterialTheme.typography.bodySmall)
                                AssetClass.values().filter { it != AssetClass.CASH }.chunked(3).forEach { classRow ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        classRow.forEach { assetClass ->
                                            FilterChip(
                                                selected = screenState.assetClassSelection == assetClass.name,
                                                onClick = { portfolioViewModel.selectAssetClass(assetClass.name) },
                                                label = { Text(assetClass.name) }
                                            )
                                        }
                                    }
                                }
                                Button(onClick = portfolioViewModel::confirmSelectedInstrumentClassification) {
                                    Text("Confirmar clasificación seleccionada")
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
                                    portfolioViewModel.registerListing(
                                        RegisterListingRequest(
                                            instrumentName = instrumentName,
                                            instrumentType = instrumentType,
                                            mic = listingMic,
                                            localSymbol = listingSymbol,
                                            tradingCurrency = listingCurrency,
                                            timezone = listingTimezone,
                                            calendarId = listingCalendar
                                        )
                                    )
                                    instrumentName = ""
                                    listingSymbol = ""
                                },
                                enabled = listingSymbol.isNotBlank() &&
                                    listingMic.matches(Regex("[A-Z0-9]{4}")) &&
                                    listingCurrency.matches(Regex("[A-Z]{3}")) &&
                                    listingTimezone.isNotBlank() && listingCalendar.isNotBlank() &&
                                    (selectedInstrumentId != null || instrumentName.isNotBlank() && instrumentType.isNotBlank())
                            ) { Text(if (selectedInstrumentId == null) "Crear instrumento y listing" else "Añadir listing") }

                            if (selectedListingId != null) {
                                HorizontalDivider()
                                Text("Mapping de proveedor EODHD", style = MaterialTheme.typography.titleSmall)
                                Text("Introduce el símbolo y código de exchange exactos de EODHD. Al confirmar, el mapping queda marcado como verificado por el usuario.")
                                OutlinedTextField(
                                    value = eodhdProviderSymbol,
                                    onValueChange = { eodhdProviderSymbol = it.trim() },
                                    label = { Text("Símbolo EODHD (p. ej. AAPL.US)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = eodhdProviderExchange,
                                    onValueChange = { eodhdProviderExchange = it.uppercase() },
                                    label = { Text("Exchange EODHD (p. ej. US)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        portfolioViewModel.registerEodhdMapping(
                                            selectedListingId,
                                            eodhdProviderSymbol,
                                            eodhdProviderExchange
                                        )
                                        eodhdProviderSymbol = ""
                                        eodhdProviderExchange = ""
                                    },
                                    enabled = eodhdProviderSymbol.isNotBlank() && eodhdProviderExchange.isNotBlank()
                                ) { Text("Confirmar mapping EODHD") }
                            }

                            HorizontalDivider()
                            Text("Excepción extraordinaria de mercado", style = MaterialTheme.typography.titleSmall)
                            Text("Registra el boletín oficial del operador cuando una decisión extraordinaria altere la sesión. El decreto es evidencia complementaria.")
                            OutlinedTextField(
                                value = overrideExchange,
                                onValueChange = { overrideExchange = it.uppercase() },
                                label = { Text("Exchange EODHD") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = overrideSessionDate,
                                onValueChange = { overrideSessionDate = it },
                                label = { Text("Fecha de sesión (AAAA-MM-DD)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                MarketSessionOverrideType.entries.forEach { type ->
                                    FilterChip(
                                        selected = overrideType == type,
                                        onClick = { overrideType = type },
                                        label = { Text(type.name) }
                                    )
                                }
                            }
                            if (overrideType != MarketSessionOverrideType.FULL_CLOSURE) {
                                OutlinedTextField(
                                    value = overrideCloseTime,
                                    onValueChange = { overrideCloseTime = it },
                                    label = { Text("Hora local de cierre (HH:MM)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            OutlinedTextField(
                                value = overrideAnnouncedAt,
                                onValueChange = { overrideAnnouncedAt = it },
                                label = { Text("Anunciado en UTC (AAAA-MM-DDTHH:MM:SSZ)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = overrideBulletinUrl,
                                onValueChange = { overrideBulletinUrl = it },
                                label = { Text("URL HTTPS del boletín oficial del operador") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = overrideDecreeUrl,
                                onValueChange = { overrideDecreeUrl = it },
                                label = { Text("URL del decreto (opcional)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    portfolioViewModel.recordMarketSessionOverride(
                                        exchangeCode = overrideExchange,
                                        sessionDate = overrideSessionDate,
                                        type = overrideType,
                                        finalCloseTimeLocal = overrideCloseTime,
                                        announcedAtUtc = overrideAnnouncedAt,
                                        operatorBulletinUrl = overrideBulletinUrl,
                                        governmentDecreeUrl = overrideDecreeUrl
                                    )
                                    overrideSessionDate = ""
                                    overrideAnnouncedAt = ""
                                    overrideCloseTime = ""
                                    overrideBulletinUrl = ""
                                    overrideDecreeUrl = ""
                                },
                                enabled = overrideExchange.isNotBlank() &&
                                    overrideSessionDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) &&
                                    overrideAnnouncedAt.endsWith("Z") &&
                                    overrideBulletinUrl.startsWith("https://") &&
                                    (overrideType != MarketSessionOverrideType.EARLY_CLOSE || overrideCloseTime.matches(Regex("\\d{2}:\\d{2}")))
                            ) { Text("Guardar excepción oficial") }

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
                                                portfolioViewModel.selectTransferSource(account.id)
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
                                            onClick = { portfolioViewModel.selectTransferTarget(account.id) },
                                            label = { Text(account.displayName) }
                                        )
                                    }
                                }
                                OutlinedTextField(cashFlowCurrency, { cashFlowCurrency = it.uppercase().take(3) }, label = { Text("Divisa de la transferencia (ISO 4217)") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(transferAmount, { transferAmount = it }, label = { Text("Importe en $cashFlowCurrency") }, modifier = Modifier.fillMaxWidth())
                            } else {
                                if (eventType == "BUY" || eventType == "SELL") {
                                    Text("Cuenta de ejecución")
                                    AccountSelectionChips(
                                        accounts = brokerAccounts,
                                        selectedAccountId = operationAccountId,
                                        onSelect = portfolioViewModel::selectOperationAccount
                                    )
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
                                    AccountSelectionChips(
                                        accounts = brokerAccounts,
                                        selectedAccountId = operationAccountId,
                                        onSelect = portfolioViewModel::selectOperationAccount
                                    )
                                    }
                                    OutlinedTextField(cashFlowCurrency, { cashFlowCurrency = it.uppercase().take(3) }, label = { Text("Divisa del efectivo (ISO 4217)") }, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(cashFlow, { cashFlow = it }, label = { Text("Importe en $cashFlowCurrency") }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            Button(onClick = {
                                selected?.let { portfolio ->
                                    portfolioViewModel.recordOperation(
                                        RecordPortfolioOperationRequest(
                                            portfolio = portfolio,
                                            eventType = eventType,
                                            cashFlowCurrency = cashFlowCurrency,
                                            cashFlow = cashFlow,
                                            quantity = quantity,
                                            unitPrice = price,
                                            fee = fee,
                                            cashFlowAttribution = cashFlowAttribution,
                                            operationAccountId = operationAccountId,
                                            brokerAccounts = brokerAccounts,
                                            selectedInstrument = instruments.firstOrNull { it.id == selectedInstrumentId },
                                            selectedListing = listings.firstOrNull { it.id == selectedListingId },
                                            transferSourceAccountId = transferSourceAccountId,
                                            transferTargetAccountId = transferTargetAccountId,
                                            transferAmount = transferAmount
                                        )
                                    )
                                }
                            }, enabled = selected != null &&
                                (eventType != "TRANSFER" || brokerAccounts.size >= 2) &&
                                ((eventType != "BUY" && eventType != "SELL") || selectedListingId != null)) {
                                Text(if (eventType == "TRANSFER") "Transferir entre cuentas" else "Registrar operación")
                            }
                            PortfolioLedgerSummarySection(
                                ledgerSummary = ledgerSummary,
                                accountLedgerSummary = accountLedgerSummary,
                                accounts = brokerAccounts,
                                selectedAccountId = screenState.selectedAccountId,
                                onSelectAccount = portfolioViewModel::selectAccountFilter
                            )
                            Text("Valoración de mercado", style = MaterialTheme.typography.titleMedium)
                            Text(screenState.marketValuationSummary, style = MaterialTheme.typography.bodyMedium)
                            Text("Riesgo y concentración", style = MaterialTheme.typography.titleMedium)
                            Text(screenState.riskReportSummary, style = MaterialTheme.typography.bodyMedium)
                            HorizontalDivider()
                            Text("Informes periódicos", style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = portfolioViewModel::generatePeriodicReport) {
                                    Text("Informe de cartera")
                                }
                                Button(
                                    onClick = portfolioViewModel::generateGlobalPeriodicReport,
                                    enabled = portfolios.isNotEmpty()
                                ) {
                                    Text("Informe global")
                                }
                            }
                            Text(screenState.periodicReportSummary, style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(
                                onClick = portfolioViewModel::sharePeriodicReportCsv,
                                enabled = screenState.periodicReportCsv != null
                            ) {
                                Text("Compartir / exportar CSV")
                            }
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
                                                portfolioViewModel.correctTransfer(portfolio.id, transferId)
                                            }
                                        }) { Text("Confirmar corrección") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showCorrectionConfirmation = false }) { Text("Cancelar") }
                                    }
                                )
                            }
                        }
                        screenState.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                        commandState.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                        LaunchedEffect(commandState.ledgerRevision) {
                            if (commandState.message == "Operación registrada" ||
                                commandState.message == "Transferencia registrada") {
                                quantity = ""
                                price = ""
                                fee = "0"
                                cashFlow = ""
                                transferAmount = ""
                            }
                        }
                    }
                }
            }
}

@Composable
private fun PortfolioHeader() {
    Text("AportIQ", style = MaterialTheme.typography.headlineMedium)
    Text("Foundation 0.1 · Libro contable local")
}

@Composable
private fun PortfolioListSection(
    portfolios: List<PortfolioEntity>,
    selectedPortfolio: PortfolioEntity?,
    onSelect: (PortfolioEntity) -> Unit
) {
    Text("Carteras", style = MaterialTheme.typography.titleMedium)
    LazyColumn(
        Modifier.heightIn(max = 160.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(portfolios, key = { it.id }) { portfolio ->
            ListItem(
                modifier = Modifier.clickable { onSelect(portfolio) },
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
private fun AccountSelectionChips(
    accounts: List<BrokerAccountEntity>,
    selectedAccountId: String?,
    onSelect: (String) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        accounts.forEach { account ->
            FilterChip(
                selected = selectedAccountId == account.id,
                onClick = { onSelect(account.id) },
                label = { Text(account.displayName) }
            )
        }
    }
}

@Composable
private fun PortfolioLedgerSummarySection(
    ledgerSummary: String,
    accountLedgerSummary: String,
    accounts: List<BrokerAccountEntity>,
    selectedAccountId: String?,
    onSelectAccount: (String?) -> Unit
) {
    Text("Estado contable", style = MaterialTheme.typography.titleSmall)
    Text(ledgerSummary, style = MaterialTheme.typography.bodyMedium)
    Text("Movimientos por cuenta", style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = selectedAccountId == null,
            onClick = { onSelectAccount(null) },
            label = { Text("Todas") }
        )
        accounts.forEach { account ->
            FilterChip(
                selected = selectedAccountId == account.id,
                onClick = { onSelectAccount(account.id) },
                label = { Text(account.displayName) }
            )
        }
    }
    Text(accountLedgerSummary, style = MaterialTheme.typography.bodySmall)
}
