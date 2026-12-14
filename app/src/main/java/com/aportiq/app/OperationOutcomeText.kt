package com.aportiq.app

import com.aportiq.core.data.BrokerAccountEntity

/** Spanish text saying what an operation recorded and where (#348); amounts are the ones the user typed. */
object OperationOutcomeText {
    fun registered(kind: OperationKind, amount: String, currency: String, account: BrokerAccountEntity?): String {
        val what = if (kind == OperationKind.DEPOSIT) "Depósito de $amount $currency registrado"
        else "Retirada de $amount $currency registrada"
        return "$what ${where(account)}."
    }

    fun trade(
        kind: OperationKind, quantity: String, symbol: String, price: String, currency: String,
        account: BrokerAccountEntity?
    ): String {
        val what = if (kind == OperationKind.BUY) "Compra" else "Venta"
        return "$what de $quantity $symbol a $price $currency registrada ${where(account)}."
    }

    /** The text for a request that was just recorded. */
    fun of(request: RecordPortfolioOperationRequest): String {
        val kind = OperationKind.fromCode(request.eventType)
        val account = request.brokerAccounts.firstOrNull { it.id == request.operationAccountId }
        return when {
            kind == OperationKind.TRANSFER ->
                "Transferencia de ${request.transferAmount.trim()} ${request.cashFlowCurrency} registrada."
            kind.isTrade -> trade(
                kind, request.quantity.trim(), request.selectedListing?.localSymbol.orEmpty(),
                request.unitPrice.trim(), request.selectedListing?.tradingCurrency ?: request.portfolio.baseCurrency,
                account
            )
            else -> registered(
                kind, request.cashFlow.trim(), request.cashFlowCurrency,
                account.takeIf { request.cashFlowAttribution == "ACCOUNT" }
            )
        }
    }

    private fun where(account: BrokerAccountEntity?): String =
        account?.let { "en ${ContextText.accountLabel(it)}" } ?: "en la cartera"
}
