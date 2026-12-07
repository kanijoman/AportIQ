package com.aportiq.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LedgerTransferPairValidatorTest {
    @Test
    fun acceptsBalancedTransferPairWithDistinctAccounts() {
        LedgerTransferPairValidator.validate(
            leg(id = "out", type = "TRANSFER_OUT", account = "account-a", amount = "-40", transferId = "transfer-1"),
            leg(id = "in", type = "TRANSFER_IN", account = "account-b", amount = "40", transferId = "transfer-1")
        )
    }

    @Test
    fun acceptsBalancedCorrectionPairLinkedToOriginalTransfer() {
        LedgerTransferPairValidator.validate(
            leg(
                id = "correction-out", type = "TRANSFER_OUT", account = "account-b",
                amount = "-40", transferId = "correction-1", reversesTransferId = "transfer-1"
            ),
            leg(
                id = "correction-in", type = "TRANSFER_IN", account = "account-a",
                amount = "40", transferId = "correction-1", reversesTransferId = "transfer-1"
            ),
            correctionOfTransferId = "transfer-1"
        )
    }

    @Test
    fun rejectsUnbalancedAmountsAndMismatchedCurrency() {
        assertThrows(IllegalArgumentException::class.java) {
            LedgerTransferPairValidator.validate(
                leg(id = "out", type = "TRANSFER_OUT", account = "a", amount = "-40", transferId = "t"),
                leg(id = "in", type = "TRANSFER_IN", account = "b", amount = "39", transferId = "t")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LedgerTransferPairValidator.validate(
                leg(id = "out-2", type = "TRANSFER_OUT", account = "a", amount = "-40", transferId = "t2"),
                leg(id = "in-2", type = "TRANSFER_IN", account = "b", amount = "40", transferId = "t2", currency = "USD")
            )
        }
    }

    @Test
    fun rejectsSameAccountDuplicateIdsAndWrongCorrectionReference() {
        assertThrows(IllegalArgumentException::class.java) {
            LedgerTransferPairValidator.validate(
                leg(id = "same", type = "TRANSFER_OUT", account = "a", amount = "-40", transferId = "t"),
                leg(id = "same", type = "TRANSFER_IN", account = "b", amount = "40", transferId = "t")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LedgerTransferPairValidator.validate(
                leg(id = "out-2", type = "TRANSFER_OUT", account = "a", amount = "-40", transferId = "t2"),
                leg(id = "in-2", type = "TRANSFER_IN", account = "a", amount = "40", transferId = "t2")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LedgerTransferPairValidator.validate(
                leg(id = "correction-out", type = "TRANSFER_OUT", account = "b", amount = "-40",
                    transferId = "correction-1", reversesTransferId = "other-transfer"),
                leg(id = "correction-in", type = "TRANSFER_IN", account = "a", amount = "40",
                    transferId = "correction-1", reversesTransferId = "other-transfer"),
                correctionOfTransferId = "transfer-1"
            )
        }
    }

    @Test
    fun preservesTransferAmountsAsDecimalValues() {
        LedgerTransferPairValidator.validate(
            leg(id = "out", type = "TRANSFER_OUT", account = "a", amount = "-0.10", transferId = "t"),
            leg(id = "in", type = "TRANSFER_IN", account = "b", amount = "0.1", transferId = "t")
        )
        assertEquals("0.10", leg(id = "out", type = "TRANSFER_OUT", account = "a", amount = "-0.10", transferId = "t").cashAmount)
    }

    private fun leg(
        id: String,
        type: String,
        account: String,
        amount: String,
        transferId: String,
        currency: String = "EUR",
        reversesTransferId: String? = null
    ) = LedgerEventEntity(
        id = id,
        portfolioId = "portfolio-1",
        instrumentId = null,
        type = type,
        currency = currency,
        quantity = "0",
        unitPrice = "0",
        fee = "0",
        cashAmount = amount,
        occurredAtEpochMillis = 100L,
        brokerAccountId = account,
        accountAttribution = "ACCOUNT",
        transferId = transferId,
        reversesTransferId = reversesTransferId
    )
}
