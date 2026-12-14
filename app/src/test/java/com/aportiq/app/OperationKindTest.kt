package com.aportiq.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #343: the operation shortcuts speak Spanish and say what is still missing instead of just disabling the button. */
class OperationKindTest {
    @Test fun everyCodeHasItsShortcutAndSubmitText() {
        val labels = OperationKind.entries.associate { it.code to (it.shortcut to it.submit) }
        assertEquals(
            mapOf(
                "DEPOSIT" to ("Depositar" to "Registrar depósito"),
                "WITHDRAWAL" to ("Retirar" to "Registrar retirada"),
                "BUY" to ("Comprar" to "Registrar compra"),
                "SELL" to ("Vender" to "Registrar venta"),
                "TRANSFER" to ("Transferir" to "Transferir entre cuentas")
            ),
            labels
        )
    }

    @Test fun anUnknownCodeFallsBackToDeposit() {
        assertEquals(OperationKind.DEPOSIT, OperationKind.fromCode("DEPOSIT"))
        assertEquals(OperationKind.DEPOSIT, OperationKind.fromCode("lo que sea"))
        assertEquals(OperationKind.SELL, OperationKind.fromCode("SELL"))
    }

    private fun missing(
        kind: OperationKind, amount: String = "", quantity: String = "", price: String = "",
        listing: Boolean = false, account: Boolean = true, accounts: Int = 2
    ) = OperationReadiness.missing(kind, amount, quantity, price, listing, account, accounts)

    @Test fun aDepositNeedsAnAccountAndAnAmount() {
        assertEquals("Elige una cuenta arriba.", missing(OperationKind.DEPOSIT, amount = "100", account = false))
        assertEquals("Escribe el importe.", missing(OperationKind.DEPOSIT))
        assertNull(missing(OperationKind.DEPOSIT, amount = "100"))
        assertNull(missing(OperationKind.WITHDRAWAL, amount = "5.5"))
    }

    @Test fun anAmountThatIsNotAPositiveNumberIsReported() {
        assertEquals("El importe debe ser un número positivo.", missing(OperationKind.DEPOSIT, amount = "abc"))
        assertEquals("El importe debe ser un número positivo.", missing(OperationKind.WITHDRAWAL, amount = "-3"))
        assertEquals("El importe debe ser un número positivo.", missing(OperationKind.DEPOSIT, amount = "0"))
    }

    @Test fun aTradeNeedsListingQuantityAndPrice() {
        assertEquals("Elige el instrumento y su listing.", missing(OperationKind.BUY, quantity = "1", price = "2"))
        assertEquals("Escribe la cantidad.", missing(OperationKind.BUY, price = "2", listing = true))
        assertEquals("Escribe el precio unitario.", missing(OperationKind.SELL, quantity = "1", listing = true))
        assertEquals(
            "La cantidad debe ser un número positivo.",
            missing(OperationKind.SELL, quantity = "x", price = "2", listing = true)
        )
        assertNull(missing(OperationKind.SELL, quantity = "1", price = "2", listing = true))
    }

    @Test fun aTransferNeedsAtLeastTwoAccountsAndAnAmount() {
        assertEquals("Necesitas al menos dos cuentas para transferir.", missing(OperationKind.TRANSFER, accounts = 1))
        assertEquals("Escribe el importe.", missing(OperationKind.TRANSFER))
        assertNull(missing(OperationKind.TRANSFER, amount = "10"))
    }
}
