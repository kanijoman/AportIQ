package com.aportiq.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.aportiq.core.data.PortfolioEntity
import java.math.BigDecimal

@Composable
fun OperationsTab(
    portfolioViewModel: PortfolioViewModel,
    screenState: PortfolioScreenState,
    commandState: PortfolioCommandState
) {
    if (screenState.selectedPortfolio == null) {
        NoPortfolioSelected()
        return
    }
    DataCard("Efectivo y posiciones") { SummaryBlock(screenState.ledgerSummary) }
    RegisterOperationSection(portfolioViewModel, screenState, commandState)
    TransferCorrectionsSection(portfolioViewModel, screenState)
    HorizontalDivider()
    ManageInstrumentsSection(portfolioViewModel, screenState)
}

@Composable
private fun RegisterOperationSection(
    portfolioViewModel: PortfolioViewModel,
    screenState: PortfolioScreenState,
    commandState: PortfolioCommandState
) {
    val selected = screenState.selectedPortfolio ?: return
    val form = rememberSaveable(selected.id, saver = OperationForm.Saver) {
        OperationForm(cashFlowCurrency = selected.baseCurrency)
    }
    SectionTitle("¿Qué quieres hacer?")
    ChipRow {
        OperationKind.entries.forEach { kind ->
            FilterChip(
                selected = form.kind == kind,
                onClick = { form.eventType = kind.code },
                label = { Text(kind.shortcut, style = MaterialTheme.typography.titleSmall) }
            )
        }
    }
    when {
        form.isTransfer -> TransferFields(portfolioViewModel, screenState, form)
        form.needsListing -> TradeFields(portfolioViewModel, screenState, form)
        else -> CashFlowFields(screenState, form)
    }
    val missing = OperationReadiness.missing(
        kind = form.kind,
        amount = if (form.isTransfer) form.transferAmount else form.cashFlow,
        quantity = form.quantity,
        unitPrice = form.price,
        hasListing = screenState.selectedListingId != null,
        hasActiveAccount = screenState.operationAccountId != null,
        accountCount = screenState.brokerAccounts.size
    )
    missing?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    Button(
        onClick = { portfolioViewModel.recordOperation(operationRequest(selected, screenState, form)) },
        enabled = missing == null
    ) { Text(form.kind.submit) }
    commandState.message?.let { StatusMessage(it) }
    ClearAmountsWhenRecorded(commandState.ledgerRevision, form)
}

/** The ledger revision only grows when an operation was recorded, whatever the message says. */
@Composable
private fun ClearAmountsWhenRecorded(ledgerRevision: Int, form: OperationForm) {
    var seenRevision by rememberSaveable { mutableIntStateOf(ledgerRevision) }
    LaunchedEffect(ledgerRevision) {
        if (ledgerRevision != seenRevision) {
            seenRevision = ledgerRevision
            form.clearAmounts()
        }
    }
}

private fun operationRequest(
    portfolio: PortfolioEntity,
    screenState: PortfolioScreenState,
    form: OperationForm
) = RecordPortfolioOperationRequest(
    portfolio = portfolio,
    eventType = form.eventType,
    cashFlowCurrency = form.cashFlowCurrency,
    cashFlow = form.cashFlow,
    quantity = form.quantity,
    unitPrice = form.price,
    fee = form.fee,
    cashFlowAttribution = form.cashFlowAttribution,
    operationAccountId = screenState.operationAccountId,
    brokerAccounts = screenState.brokerAccounts,
    selectedInstrument = screenState.instruments.firstOrNull { it.id == screenState.selectedInstrumentId },
    selectedListing = screenState.listings.firstOrNull { it.id == screenState.selectedListingId },
    transferSourceAccountId = screenState.transferSourceAccountId,
    transferTargetAccountId = screenState.transferTargetAccountId,
    transferAmount = form.transferAmount
)

@Composable
private fun TransferFields(
    portfolioViewModel: PortfolioViewModel,
    screenState: PortfolioScreenState,
    form: OperationForm
) {
    Text("Cuenta de origen")
    ChipRow {
        screenState.brokerAccounts.forEach { account ->
            FilterChip(
                selected = screenState.transferSourceAccountId == account.id,
                onClick = { portfolioViewModel.selectTransferSource(account.id) },
                label = { Text(accountLabel(account)) }
            )
        }
    }
    Text("Cuenta de destino")
    ChipRow {
        screenState.brokerAccounts.filter { it.id != screenState.transferSourceAccountId }.forEach { account ->
            FilterChip(
                selected = screenState.transferTargetAccountId == account.id,
                onClick = { portfolioViewModel.selectTransferTarget(account.id) },
                label = { Text(accountLabel(account)) }
            )
        }
    }
    Field(
        "Divisa de la transferencia (ISO 4217)", form.cashFlowCurrency,
        { form.cashFlowCurrency = it.uppercase().take(ISO_CURRENCY_LENGTH) }
    )
    Field("Importe en ${form.cashFlowCurrency}", form.transferAmount, { form.transferAmount = it })
}

@Composable
private fun TradeFields(
    portfolioViewModel: PortfolioViewModel,
    screenState: PortfolioScreenState,
    form: OperationForm
) {
    ActiveAccountLine(screenState)
    InstrumentPicker(portfolioViewModel, screenState)
    val chosenListing = screenState.listings.firstOrNull { it.id == screenState.selectedListingId }
    Text(
        chosenListing?.let { "${it.localSymbol} · ${it.mic} · ${it.tradingCurrency}" }
            ?: "Elige un instrumento y su listing (si aún no existe, añádelo abajo en «Instrumentos y mercados»)."
    )
    FieldRow {
        Field("Cantidad", form.quantity, { form.quantity = it }, Modifier.weight(1f))
        Field("Precio unitario", form.price, { form.price = it }, Modifier.weight(1f))
    }
    Field("Comisión", form.fee, { form.fee = it })
}

@Composable
private fun CashFlowFields(
    screenState: PortfolioScreenState,
    form: OperationForm
) {
    if (form.cashFlowAttribution == "ACCOUNT") ActiveAccountLine(screenState)
    Field("Importe en ${form.cashFlowCurrency}", form.cashFlow, { form.cashFlow = it })
    var advanced by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { advanced = !advanced }) {
        Text(if (advanced) "Ocultar opciones avanzadas" else "Opciones avanzadas (divisa, atribución)")
    }
    if (advanced) {
        Field(
            "Divisa del efectivo (ISO 4217)", form.cashFlowCurrency,
            { form.cashFlowCurrency = it.uppercase().take(ISO_CURRENCY_LENGTH) }
        )
        Text("Atribución del movimiento")
        ChipRow {
            FilterChip(
                selected = form.cashFlowAttribution == "ACCOUNT",
                onClick = { form.cashFlowAttribution = "ACCOUNT" },
                label = { Text("A la cuenta activa") }
            )
            FilterChip(
                selected = form.cashFlowAttribution == "PORTFOLIO",
                onClick = { form.cashFlowAttribution = "PORTFOLIO" },
                label = { Text("A la cartera (sin cuenta)") }
            )
        }
    }
}

@Composable
private fun ActiveAccountLine(screenState: PortfolioScreenState) {
    val active = screenState.brokerAccounts.firstOrNull { it.id == screenState.operationAccountId }
    Text(ContextText.activeAccountLine(active), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ManageInstrumentsSection(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    var open by rememberSaveable { mutableStateOf(false) }
    SectionTitle("Instrumentos y mercados")
    TextButton(onClick = { open = !open }) {
        Text(if (open) "Ocultar" else "Añadir o gestionar instrumentos, listings y clasificación")
    }
    if (open) InstrumentsSection(portfolioViewModel, screenState)
}

@Composable
private fun TransferCorrectionsSection(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    val selected = screenState.selectedPortfolio ?: return
    var pendingTransferId by rememberSaveable { mutableStateOf<String?>(null) }
    screenState.correctableTransfers.forEach { (originalOut, originalIn) ->
        val accounts = screenState.brokerAccounts
        val source = accounts.firstOrNull { it.id == originalOut.brokerAccountId }?.displayName ?: "origen"
        val target = accounts.firstOrNull { it.id == originalIn.brokerAccountId }?.displayName ?: "destino"
        val amount = BigDecimal(originalOut.cashAmount).abs()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "Transferencia ${originalOut.transferId?.take(ID_PREVIEW_LENGTH)}: $source → $target · " +
                    UiFormat.money(amount, originalOut.currency),
                Modifier.weight(1f)
            )
            TextButton(onClick = { pendingTransferId = originalOut.transferId }) { Text("Corregir") }
        }
    }
    pendingTransferId?.let { transferId ->
        ConfirmDialog(
            title = "Corregir transferencia",
            text = "Se registrará una nueva transferencia inversa y vinculada a la original. " +
                "La corrección solo se aceptará si la cuenta receptora conserva efectivo suficiente. " +
                "El historial original no se borrará.",
            confirmLabel = "Confirmar corrección",
            onConfirm = {
                pendingTransferId = null
                portfolioViewModel.correctTransfer(selected.id, transferId)
            },
            onDismiss = { pendingTransferId = null }
        )
    }
}
