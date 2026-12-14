package com.aportiq.app

import java.math.BigDecimal

/** The operations the user can register, with the Spanish text of their shortcut and submit button (#343). */
enum class OperationKind(val code: String, val shortcut: String, val submit: String) {
    DEPOSIT("DEPOSIT", "Depositar", "Registrar depósito"),
    WITHDRAWAL("WITHDRAWAL", "Retirar", "Registrar retirada"),
    BUY("BUY", "Comprar", "Registrar compra"),
    SELL("SELL", "Vender", "Registrar venta"),
    TRANSFER("TRANSFER", "Transferir", "Transferir entre cuentas");

    val isTrade: Boolean get() = this == BUY || this == SELL

    companion object {
        fun fromCode(code: String): OperationKind = entries.firstOrNull { it.code == code } ?: DEPOSIT
    }
}

/** Tells what is still missing to register an operation, so the button is never disabled without a reason. */
object OperationReadiness {
    @Suppress("LongParameterList") // one value per field the form shows
    fun missing(
        kind: OperationKind,
        amount: String,
        quantity: String,
        unitPrice: String,
        hasListing: Boolean,
        hasActiveAccount: Boolean,
        accountCount: Int
    ): String? = when {
        kind == OperationKind.TRANSFER && accountCount < 2 -> "Necesitas al menos dos cuentas para transferir."
        kind != OperationKind.TRANSFER && !hasActiveAccount -> "Elige una cuenta arriba."
        kind.isTrade && !hasListing -> "Elige el instrumento y su listing."
        kind.isTrade -> positive(quantity, "la cantidad", "Escribe la cantidad.")
            ?: positive(unitPrice, "el precio unitario", "Escribe el precio unitario.")
        else -> positive(amount, "el importe", "Escribe el importe.")
    }

    private fun positive(text: String, what: String, empty: String): String? {
        if (text.isBlank()) return empty
        val value = text.trim().toBigDecimalOrNull()
        return if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            "${what.replaceFirstChar { it.uppercase() }} debe ser un número positivo."
        } else null
    }
}
