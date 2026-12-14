package com.aportiq.app

import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.BrokerAccountMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Regression (#348): registering a deposit seemed to do nothing. The result sat below the fold, was the same text
 * every time (so a second deposit changed nothing the screen could notice) and never said what was recorded.
 */
class CommandFeedbackTest {
    @Test fun theSameMessageTwiceIsStillANewEvent() {
        val first = PortfolioCommandState().withMessage("Operación registrada", ledgerChanged = true)
        val second = first.withMessage("Operación registrada", ledgerChanged = true)
        assertEquals(first.message, second.message)
        assertNotEquals(first.messageSeq, second.messageSeq)
        assertEquals(2, second.ledgerRevision)
    }

    @Test fun aFailureIsAnEventButDoesNotTouchTheLedgerRevision() {
        val failed = PortfolioCommandState(ledgerRevision = 3).withMessage("Escribe el importe.")
        assertEquals(3, failed.ledgerRevision)
        assertEquals(1, failed.messageSeq)
    }

    private val account = BrokerAccountEntity("a", "MANUAL", "Manual", BrokerAccountMode.REAL)

    @Test fun eachOperationSaysWhatWasRecordedAndWhere() {
        assertEquals(
            "Depósito de 100 EUR registrado en Manual · real.",
            OperationOutcomeText.registered(OperationKind.DEPOSIT, "100", "EUR", account)
        )
        assertEquals(
            "Retirada de 25.5 EUR registrada en Manual · real.",
            OperationOutcomeText.registered(OperationKind.WITHDRAWAL, "25.5", "EUR", account)
        )
        assertEquals(
            "Compra de 3 AAPL a 10 USD registrada en Manual · real.",
            OperationOutcomeText.trade(OperationKind.BUY, "3", "AAPL", "10", "USD", account)
        )
        assertEquals(
            "Venta de 3 AAPL a 10 USD registrada en Manual · real.",
            OperationOutcomeText.trade(OperationKind.SELL, "3", "AAPL", "10", "USD", account)
        )
    }

    @Test fun anOperationWithoutAnAccountIsAttributedToThePortfolio() {
        assertEquals(
            "Depósito de 5 EUR registrado en la cartera.",
            OperationOutcomeText.registered(OperationKind.DEPOSIT, "5", "EUR", null)
        )
    }
}
