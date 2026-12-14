package com.aportiq.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aportiq.core.data.BrokerAccountMode
import com.aportiq.core.data.PaperOrderProposalEntity
import java.time.ZoneId
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderType
import java.math.BigDecimal

private const val QUOTE_READY_PREFIX = "EODHD delayed"
private val CLOSED_ORDER_STATUSES = setOf("FILLED", "CANCELLED", "REJECTED", "EXPIRED")
private val CardPadding = 12.dp

private fun formatMillis(epochMillis: Long) = UiFormat.dateTime(epochMillis, ZoneId.systemDefault())

@Composable
fun PaperTab(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    if (screenState.selectedPortfolio == null) {
        NoPortfolioSelected()
        return
    }
    StaleDataNotice("Paper: simulación local sin dinero real. Solo las cuentas paper aceptan propuestas paper.")
    ContextText.paperTabHint(
        active = screenState.brokerAccounts.firstOrNull { it.id == screenState.operationAccountId },
        hasPaperAccount = screenState.brokerAccounts.any { it.mode == BrokerAccountMode.PAPER }
    )?.let { StaleDataNotice(it) }
    SectionTitle("Paper trading · propuestas supervisadas")
    Text(
        "Simulación local sin conexión a broker real. " +
            "Aprobar una propuesta envía su payload exacto al PaperBroker local."
    )
    PaperQuoteSection(portfolioViewModel, screenState)
    PaperProposalForm(portfolioViewModel, screenState)
    PaperQueueSection(portfolioViewModel, screenState)
    PaperOrdersSection(portfolioViewModel, screenState)
}

@Composable
private fun PaperQuoteSection(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    OutlinedButton(
        onClick = portfolioViewModel::refreshPaperQuote,
        enabled = screenState.eodhdTokenConfigured &&
            screenState.selectedListingId != null &&
            !screenState.paperQuoteInProgress
    ) {
        Text(if (screenState.paperQuoteInProgress) "Consultando bid/ask…" else "Consultar bid/ask retrasado")
    }
    Text(screenState.paperQuoteSummary, style = MaterialTheme.typography.bodySmall)
    Text(screenState.paperExecutionPolicySummary, style = MaterialTheme.typography.bodySmall)
    OutlinedButton(
        onClick = portfolioViewModel::processPendingPaperOrders,
        enabled = screenState.selectedListingId != null && screenState.operationAccountId != null &&
            screenState.quoteReady()
    ) { Text("Procesar órdenes pendientes de este listing") }
}

private fun PortfolioScreenState.quoteReady() = paperQuoteSummary.startsWith(QUOTE_READY_PREFIX)

private fun isPositiveDecimal(text: String) = runCatching { BigDecimal(text).signum() > 0 }.getOrDefault(false)

@Composable
private fun PaperProposalForm(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    var side by rememberSaveable { mutableStateOf(BrokerOrderSide.BUY) }
    var orderType by rememberSaveable { mutableStateOf(BrokerOrderType.MARKET) }
    var quantity by rememberSaveable { mutableStateOf("") }
    var limitPrice by rememberSaveable { mutableStateOf("") }
    val isLimit = orderType == BrokerOrderType.LIMIT

    PaperOrderChips(side, { side = it }, orderType) {
        orderType = it
        if (it == BrokerOrderType.MARKET) limitPrice = ""
    }
    Field("Cantidad simulada", quantity, { quantity = it })
    if (isLimit) Field("Precio límite en la divisa del listing", limitPrice, { limitPrice = it })
    Text(
        screenState.listings.firstOrNull { it.id == screenState.selectedListingId }?.let {
            "Instrumento: ${it.localSymbol} · ${it.mic} · ${it.tradingCurrency}"
        } ?: "Selecciona un instrumento y un listing para preparar la propuesta."
    )
    Button(
        onClick = {
            portfolioViewModel.createPaperProposal(
                side = side,
                orderType = orderType,
                quantityText = quantity,
                limitPriceText = limitPrice.takeIf { isLimit }
            )
            quantity = ""
            limitPrice = ""
        },
        enabled = screenState.operationAccountId != null && screenState.selectedInstrumentId != null &&
            screenState.selectedListingId != null && isPositiveDecimal(quantity) &&
            (!isLimit || isPositiveDecimal(limitPrice))
    ) { Text("Crear propuesta paper") }
}

@Composable
private fun PaperOrderChips(
    side: BrokerOrderSide,
    onSide: (BrokerOrderSide) -> Unit,
    orderType: BrokerOrderType,
    onOrderType: (BrokerOrderType) -> Unit
) {
    ChipRow {
        BrokerOrderSide.entries.forEach { option ->
            FilterChip(selected = side == option, onClick = { onSide(option) }, label = { Text(option.name) })
        }
    }
    ChipRow {
        listOf(BrokerOrderType.MARKET, BrokerOrderType.LIMIT).forEach { type ->
            FilterChip(selected = orderType == type, onClick = { onOrderType(type) }, label = { Text(type.name) })
        }
    }
}

@Composable
private fun PaperQueueSection(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    Text("Cola de propuestas", style = MaterialTheme.typography.titleSmall)
    if (screenState.paperProposals.isEmpty()) Text("No hay propuestas para esta cartera.")
    screenState.paperProposals.forEach { proposal ->
        val request = runCatching { PaperBrokerStateCodec.decodeRequestPayload(proposal.requestPayload) }.getOrNull()
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(CardPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    request?.let {
                        "${it.side} · ${it.orderType} · ${it.quantity} · ${it.currency}" +
                            (it.limitPrice?.let { limit -> " · límite $limit" } ?: "")
                    } ?: "Propuesta ${proposal.id.take(ID_PREVIEW_LENGTH)}"
                )
                Text("Instrumento ${proposal.instrumentId} · listing ${proposal.listingId}")
                StatusChip(proposal.status, MaterialTheme.colorScheme.onSurface)
                Text("Cuenta: ${proposal.brokerAccountId}")
                Text("Creada: ${formatMillis(proposal.createdAtEpochMillis)}")
                if (proposal.status == "PENDING") {
                    EstimateLines(
                        screenState.paperEstimates[proposal.id], screenState.paperExposureImpacts[proposal.id]
                    )
                }
                DecisionStatusLine(screenState.paperDecisions[proposal.id])
                if (proposal.status == "PENDING") {
                    PendingProposalActions(portfolioViewModel, screenState, proposal)
                } else {
                    DecidedProposalInfo(portfolioViewModel, screenState, proposal)
                }
            }
        }
    }
}

@Composable
private fun PendingProposalActions(
    portfolioViewModel: PortfolioViewModel,
    screenState: PortfolioScreenState,
    proposal: PaperOrderProposalEntity
) {
    ChipRow {
        Button(
            onClick = { portfolioViewModel.approvePaperProposal(proposal.id) },
            enabled = screenState.selectedListingId == proposal.listingId && screenState.quoteReady()
        ) { Text("Aprobar y ejecutar paper") }
        OutlinedButton(onClick = { portfolioViewModel.rejectPaperProposal(proposal.id) }) { Text("Rechazar") }
    }
}

@Composable
private fun DecidedProposalInfo(
    portfolioViewModel: PortfolioViewModel,
    screenState: PortfolioScreenState,
    proposal: PaperOrderProposalEntity
) {
    val decidedAt = proposal.decidedAtEpochMillis?.let { formatMillis(it) } ?: "—"
    Text("Decisión: ${proposal.decidedBy ?: "—"} · $decidedAt")
    proposal.decisionNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (proposal.status == "APPROVED" && screenState.paperOrders.none { it.proposalId == proposal.id }) {
        OutlinedButton(
            onClick = { portfolioViewModel.executeApprovedPaperProposal(proposal.id) },
            enabled = screenState.selectedListingId == proposal.listingId && screenState.quoteReady()
        ) { Text("Reintentar ejecución paper") }
    }
}

@Composable
private fun PaperOrdersSection(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    Text("Órdenes y ejecuciones persistidas", style = MaterialTheme.typography.titleSmall)
    screenState.paperOrders.forEach { order ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val proposal = screenState.paperProposals.firstOrNull { it.id == order.proposalId }
            Text(
                "Orden ${order.id.take(ID_PREVIEW_LENGTH)} · ${order.status} · " +
                    "listing ${proposal?.listingId ?: "—"} · cuenta ${order.brokerAccountId}",
                Modifier.weight(1f)
            )
            if (order.status !in CLOSED_ORDER_STATUSES) {
                TextButton(onClick = { portfolioViewModel.cancelPaperOrder(order.id) }) { Text("Cancelar") }
            }
        }
    }
    screenState.paperExecutions.forEach { fill ->
        Text(
            "Fill ${fill.executionId.take(ID_PREVIEW_LENGTH)} · ${fill.side} · " +
                "${fill.instrumentId} / ${fill.listingId} · ${fill.quantity} × ${fill.price} " +
                "${fill.currency} · comisión ${fill.fee}"
        )
    }
    Text(
        "Los fills se persisten en Room y se reflejan en el ledger. " +
            "Al reiniciar, el estado del simulador se restaura y se reconcilian fills pendientes.",
        style = MaterialTheme.typography.bodySmall
    )
}
