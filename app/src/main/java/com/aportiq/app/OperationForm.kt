package com.aportiq.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/** What the user is typing when registering an operation; saved across rotation and process death. */
@Stable
class OperationForm(cashFlowCurrency: String = "EUR") {
    var eventType by mutableStateOf("DEPOSIT")
    var quantity by mutableStateOf("")
    var price by mutableStateOf("")
    var fee by mutableStateOf("0")
    var cashFlow by mutableStateOf("")
    var cashFlowCurrency by mutableStateOf(cashFlowCurrency)
    var cashFlowAttribution by mutableStateOf("ACCOUNT")
    var transferAmount by mutableStateOf("")

    val kind: OperationKind get() = OperationKind.fromCode(eventType)
    val isTransfer: Boolean get() = eventType == "TRANSFER"
    val needsListing: Boolean get() = eventType == "BUY" || eventType == "SELL"

    /** After a recorded operation the amounts are cleared; kind, currency and attribution stay. */
    fun clearAmounts() {
        quantity = ""
        price = ""
        fee = "0"
        cashFlow = ""
        transferAmount = ""
    }

    companion object {
        val Saver: Saver<OperationForm, Any> = listSaver(
            save = {
                listOf(
                    it.eventType, it.quantity, it.price, it.fee, it.cashFlow,
                    it.cashFlowCurrency, it.cashFlowAttribution, it.transferAmount
                )
            },
            restore = {
                OperationForm(cashFlowCurrency = it[CURRENCY_INDEX]).apply {
                    eventType = it[0]
                    quantity = it[1]
                    price = it[2]
                    fee = it[3]
                    cashFlow = it[4]
                    cashFlowAttribution = it[6]
                    transferAmount = it[7]
                }
            }
        )
        private const val CURRENCY_INDEX = 5
    }
}
