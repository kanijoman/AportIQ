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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.aportiq.core.data.PortfolioEntity
import java.math.BigDecimal

private val EVENT_TYPES = listOf("DEPOSIT", "WITHDRAWAL", "BUY", "SELL", "TRANSFER")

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
    InstrumentsSection(portfolioViewModel, screenState)
    HorizontalDivider()
    RegisterOperationSection(portfolioViewModel, screenState, commandState)
    TransferCorrectionsSection(portfolioViewModel, screenState)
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
    Text("Registrar operación · ${selected.name}", style = MaterialTheme.typography.titleMedium)
    ChipRow {
        EVENT_TYPES.forEach { type ->
            FilterChip(selected = form.eventType == type, onClick = { form.eventType = type }, label = { Text(type) })
        }
    }
    when {
        form.isTransfer -> TransferFields(portfolioViewModel, screenState, form)
        form.needsListing -> TradeFields(portfolioViewModel, screenState, form)
        else -> CashFlowFields(portfolioViewModel, screenState, form)
    }
    Button(
        onClick = { portfolioViewModel.recordOperation(operationRequest(selected, screenState, form)) },
        enabled = (!form.isTransfer || screenState.brokerAccounts.size >= 2) &&
            (!form.needsListing || screenState.selectedListingId != null)
    ) { Text(if (form.isTransfer) "Transferir entre cuentas" else "Registrar operación") }

    LaunchedEffect(commandState.ledgerRevision) {
        if (commandState.message == "Operación registrada" || commandState.message == "Transferencia registrada") {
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
    Text("Cuenta de ejecución")
    AccountSelectionChips(
        accounts = screenState.brokerAccounts,
        selectedAccountId = screenState.operationAccountId,
        onSelect = portfolioViewModel::selectOperationAccount
    )
    val chosenListing = screenState.listings.firstOrNull { it.id == screenState.selectedListingId }
    Text(
        chosenListing?.let { "${it.localSymbol} · ${it.mic} · ${it.tradingCurrency}" }
            ?: "Selecciona un listing para registrar la operación"
    )
    FieldRow {
        Field("Cantidad", form.quantity, { form.quantity = it }, Modifier.weight(1f))
        Field("Precio unitario", form.price, { form.price = it }, Modifier.weight(1f))
    }
    Field("Comisión", form.fee, { form.fee = it })
}

@Composable
private fun CashFlowFields(
    portfolioViewModel: PortfolioViewModel,
    screenState: PortfolioScreenState,
    form: OperationForm
) {
    Text("Atribución del movimiento")
    ChipRow {
        FilterChip(
            selected = form.cashFlowAttribution == "ACCOUNT",
            onClick = { form.cashFlowAttribution = "ACCOUNT" },
            label = { Text("Cuenta") }
        )
        FilterChip(
            selected = form.cashFlowAttribution == "PORTFOLIO",
            onClick = { form.cashFlowAttribution = "PORTFOLIO" },
            label = { Text("Cartera") }
        )
    }
    if (form.cashFlowAttribution == "ACCOUNT") {
        AccountSelectionChips(
            accounts = screenState.brokerAccounts,
            selectedAccountId = screenState.operationAccountId,
            onSelect = portfolioViewModel::selectOperationAccount
        )
    }
    Field(
        "Divisa del efectivo (ISO 4217)", form.cashFlowCurrency,
        { form.cashFlowCurrency = it.uppercase().take(ISO_CURRENCY_LENGTH) }
    )
    Field("Importe en ${form.cashFlowCurrency}", form.cashFlow, { form.cashFlow = it })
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
                    UiFormat.money(amount, originalOut.currency)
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
