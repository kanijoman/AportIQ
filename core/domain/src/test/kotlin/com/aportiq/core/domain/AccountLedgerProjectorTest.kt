package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Test

class AccountLedgerProjectorTest {
    private fun d(value: String) = BigDecimal(value)

    private fun event(
        type: LedgerType,
        amount: String,
        at: Long,
        id: String,
        account: String? = null,
        attribution: AccountAttribution = AccountAttribution.ACCOUNT,
        instrument: String? = null,
        quantity: String = "0",
        price: String = "0",
        fee: String = "0",
        transferId: String? = null,
        reversesTransferId: String? = null
    ) = LedgerEvent(
        type = type,
        currency = "EUR",
        cashAmount = d(amount),
        instrumentId = instrument,
        quantity = d(quantity),
        unitPrice = d(price),
        fee = d(fee),
        occurredAtEpochMillis = at,
        id = id,
        brokerAccountId = account,
        accountAttribution = attribution,
        transferId = transferId,
        reversesTransferId = reversesTransferId
    )

    @Test fun projectsAccountPortfolioAndLegacyCashSeparatelyAndReconciles() {
        val projection = LedgerProjector.projectDetailed(listOf(
            event(LedgerType.DEPOSIT, "100", 1, "account-deposit", account = "broker-a"),
            event(LedgerType.DEPOSIT, "20", 2, "portfolio-deposit", attribution = AccountAttribution.PORTFOLIO),
            event(LedgerType.DEPOSIT, "5", 3, "legacy-deposit", attribution = AccountAttribution.LEGACY_UNATTRIBUTED),
            event(LedgerType.TRANSFER_OUT, "-40", 4, "transfer-out", account = "broker-a", transferId = "transfer-1"),
            event(LedgerType.TRANSFER_IN, "40", 4, "transfer-in", account = "broker-b", transferId = "transfer-1")
        ))

        assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(d("125")))
        assertEquals(0, projection.accounts.getValue("broker-a").cashByCurrency.getValue("EUR").compareTo(d("60")))
        assertEquals(0, projection.accounts.getValue("broker-b").cashByCurrency.getValue("EUR").compareTo(d("40")))
        assertEquals(0, projection.cashByCurrencyAtPortfolioLevel.getValue("EUR").compareTo(d("20")))
        assertEquals(0, projection.cashByCurrencyLegacyUnattributed.getValue("EUR").compareTo(d("5")))
    }

    @Test fun buyAndSellPositionsAreProjectedWithinTheirBrokerAccount() {
        val projection = LedgerProjector.projectDetailed(listOf(
            event(LedgerType.DEPOSIT, "200", 1, "deposit", account = "broker-a"),
            event(LedgerType.BUY, "-102", 2, "buy", account = "broker-a", instrument = "ABC", quantity = "2", price = "50", fee = "2"),
            event(LedgerType.SELL, "24", 3, "sell", account = "broker-a", instrument = "ABC", quantity = "0.5", price = "50", fee = "1")
        ))

        val account = projection.accounts.getValue("broker-a")
        assertEquals(0, account.cashByCurrency.getValue("EUR").compareTo(d("122")))
        assertEquals(0, account.positions.getValue("ABC").quantity.compareTo(d("1.5")))
        assertEquals(0, projection.consolidated.positions.getValue("ABC").quantity.compareTo(d("1.5")))
    }

    @Test fun reversingAccountAttributedBuyRestoresConsolidatedAndAccountProjections() {
        val deposit = event(LedgerType.DEPOSIT, "100", 1, "deposit", account = "broker-a")
        val buy = event(
            LedgerType.BUY, "-22", 2, "buy", account = "broker-a",
            instrument = "ABC", quantity = "2", price = "10", fee = "2"
        )
        val reversal = buy.copy(
            occurredAtEpochMillis = 3,
            id = "buy-reversal",
            reversesEventId = "buy"
        )

        val projection = LedgerProjector.projectDetailed(listOf(deposit, buy, reversal))

        assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(d("100")))
        assertTrue(projection.consolidated.positions.isEmpty())
        val account = projection.accounts.getValue("broker-a")
        assertEquals(0, account.cashByCurrency.getValue("EUR").compareTo(d("100")))
        assertTrue(account.positions.isEmpty())
    }

    @Test fun rejectsTradeReversalAttributedToAnotherBrokerAccount() {
        val original = event(
            LedgerType.BUY, "-22", 2, "buy", account = "broker-a",
            instrument = "ABC", quantity = "2", price = "10", fee = "2"
        )
        val reversal = original.copy(
            occurredAtEpochMillis = 3,
            id = "buy-reversal",
            reversesEventId = "buy",
            brokerAccountId = "broker-b"
        )

        assertLedgerRejected {
            LedgerProjector.projectDetailed(listOf(
                event(LedgerType.DEPOSIT, "100", 1, "deposit", account = "broker-a"),
                original,
                reversal
            ))
        }
    }

    @Test fun rejectsBuyWithoutAccountAttribution() {
        val invalid = event(
            LedgerType.BUY, "-10", 2, "buy",
            attribution = AccountAttribution.PORTFOLIO,
            instrument = "ABC", quantity = "1", price = "10"
        )
        assertLedgerRejected { LedgerProjector.project(listOf(invalid)) }
    }

    @Test fun rejectsAccountAttributionWithoutBrokerAccountId() {
        val invalid = event(LedgerType.DEPOSIT, "10", 1, "deposit", account = null)
        assertLedgerRejected { LedgerProjector.project(listOf(invalid)) }
    }

    @Test fun rejectsPortfolioCashFlowWithBrokerAccountId() {
        val invalid = event(
            LedgerType.DEPOSIT, "10", 1, "deposit", account = "broker-a",
            attribution = AccountAttribution.PORTFOLIO
        )
        assertLedgerRejected { LedgerProjector.project(listOf(invalid)) }
    }

    @Test fun rejectsLegacyEventWithBrokerAccountId() {
        val invalid = event(
            LedgerType.DEPOSIT, "10", 1, "deposit", account = "broker-a",
            attribution = AccountAttribution.LEGACY_UNATTRIBUTED
        )
        assertLedgerRejected { LedgerProjector.project(listOf(invalid)) }
    }

    @Test fun rejectsTransferWithoutMatchingPair() {
        val outgoing = event(LedgerType.TRANSFER_OUT, "-10", 2, "out", "broker-a", transferId = "t1")
        assertLedgerRejected { LedgerProjector.project(listOf(
            event(LedgerType.DEPOSIT, "20", 1, "deposit", "broker-a"), outgoing
        )) }
    }

    @Test fun rejectsTransferWithTwoOutgoingLegs() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "30", 1, "deposit", "broker-a"),
            event(LedgerType.TRANSFER_OUT, "-10", 2, "out-1", "broker-a", transferId = "t1"),
            event(LedgerType.TRANSFER_OUT, "-10", 2, "out-2", "broker-b", transferId = "t1")
        )
        assertLedgerRejected { LedgerProjector.project(events) }
    }

    @Test fun rejectsTransferBetweenSameAccount() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "30", 1, "deposit", "broker-a"),
            event(LedgerType.TRANSFER_OUT, "-10", 2, "out", "broker-a", transferId = "t1"),
            event(LedgerType.TRANSFER_IN, "10", 2, "in", "broker-a", transferId = "t1")
        )
        assertLedgerRejected { LedgerProjector.project(events) }
    }

    @Test fun rejectsTransferWithDifferentCurrencies() {
        val outgoing = event(LedgerType.TRANSFER_OUT, "-10", 2, "out", "broker-a", transferId = "t1")
        val incoming = outgoing.copy(
            type = LedgerType.TRANSFER_IN, cashAmount = d("10"), id = "in",
            currency = "USD", brokerAccountId = "broker-b"
        )
        assertLedgerRejected { LedgerProjector.project(listOf(
            event(LedgerType.DEPOSIT, "20", 1, "deposit", "broker-a"), outgoing, incoming
        )) }
    }

    @Test fun rejectsTransferWithDifferentAmountsOrTimestamps() {
        val outgoing = event(LedgerType.TRANSFER_OUT, "-10", 2, "out", "broker-a", transferId = "t1")
        val incoming = outgoing.copy(
            type = LedgerType.TRANSFER_IN, cashAmount = d("9"), id = "in",
            brokerAccountId = "broker-b", occurredAtEpochMillis = 3
        )
        assertLedgerRejected { LedgerProjector.project(listOf(
            event(LedgerType.DEPOSIT, "20", 1, "deposit", "broker-a"), outgoing, incoming
        )) }
    }

    @Test fun rejectsTransferWithWrongSigns() {
        val outgoing = event(LedgerType.TRANSFER_OUT, "10", 2, "out", "broker-a", transferId = "t1")
        val incoming = outgoing.copy(
            type = LedgerType.TRANSFER_IN, id = "in", brokerAccountId = "broker-b"
        )
        assertLedgerRejected { LedgerProjector.project(listOf(outgoing, incoming)) }
    }

    @Test fun rejectsTransferWithTradingFieldsOrFee() {
        val outgoing = event(
            LedgerType.TRANSFER_OUT, "-10", 2, "out", "broker-a",
            fee = "1", transferId = "t1"
        )
        val incoming = outgoing.copy(
            type = LedgerType.TRANSFER_IN, cashAmount = d("10"), fee = BigDecimal.ZERO,
            id = "in", brokerAccountId = "broker-b"
        )
        assertLedgerRejected { LedgerProjector.project(listOf(
            event(LedgerType.DEPOSIT, "20", 1, "deposit", "broker-a"), outgoing, incoming
        )) }
    }

    @Test fun rejectsTransferWithoutTransferId() {
        val outgoing = event(LedgerType.TRANSFER_OUT, "-10", 2, "out", "broker-a")
        val incoming = event(LedgerType.TRANSFER_IN, "10", 2, "in", "broker-b")
        assertLedgerRejected { LedgerProjector.project(listOf(outgoing, incoming)) }
    }

    @Test fun rejectsTransferOutThatExceedsSourceAccountCash() {
        val events = listOf(
            event(LedgerType.TRANSFER_OUT, "-10", 2, "out", "broker-a", transferId = "t1"),
            event(LedgerType.TRANSFER_IN, "10", 2, "in", "broker-b", transferId = "t1")
        )
        assertLedgerRejected { LedgerProjector.project(events) }
    }

    @Test fun rejectsIndividualReversalOfTransferLeg() {
        val outgoing = event(LedgerType.TRANSFER_OUT, "-10", 2, "out", "broker-a", transferId = "t1")
        val incoming = event(LedgerType.TRANSFER_IN, "10", 2, "in", "broker-b", transferId = "t1")
        val reversal = outgoing.copy(id = "out-reversal", occurredAtEpochMillis = 3, reversesEventId = "out")
        assertLedgerRejected { LedgerProjector.project(listOf(
            event(LedgerType.DEPOSIT, "20", 1, "deposit", "broker-a"), outgoing, incoming, reversal
        )) }
    }

    @Test fun projectsPairedTransferCorrectionAsInverseMovement() {
        val projection = LedgerProjector.projectDetailed(listOf(
            event(LedgerType.DEPOSIT, "100", 1, "deposit", "broker-a"),
            event(LedgerType.TRANSFER_OUT, "-40", 2, "original-out", "broker-a", transferId = "original"),
            event(LedgerType.TRANSFER_IN, "40", 2, "original-in", "broker-b", transferId = "original"),
            event(LedgerType.TRANSFER_OUT, "-40", 3, "correction-out", "broker-b",
                transferId = "correction", reversesTransferId = "original"),
            event(LedgerType.TRANSFER_IN, "40", 3, "correction-in", "broker-a",
                transferId = "correction", reversesTransferId = "original")
        ))

        assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(d("100")))
        assertEquals(0, projection.accounts.getValue("broker-a").cashByCurrency.getValue("EUR").compareTo(d("100")))
        assertEquals(0, projection.accounts.getValue("broker-b").cashByCurrency.getValue("EUR").compareTo(d("0")))
    }

    @Test fun rejectsTransferCorrectionWithOnlyOneLeg() {
        val originalOut = event(LedgerType.TRANSFER_OUT, "-40", 2, "original-out", "broker-a", transferId = "original")
        val originalIn = event(LedgerType.TRANSFER_IN, "40", 2, "original-in", "broker-b", transferId = "original")
        val correctionOut = event(LedgerType.TRANSFER_OUT, "-40", 3, "correction-out", "broker-b",
            transferId = "correction", reversesTransferId = "original")
        assertLedgerRejected { LedgerProjector.project(listOf(originalOut, originalIn, correctionOut)) }
    }

    @Test fun rejectsDuplicateTransferCorrection() {
        val originalOut = event(LedgerType.TRANSFER_OUT, "-40", 2, "original-out", "broker-a", transferId = "original")
        val originalIn = event(LedgerType.TRANSFER_IN, "40", 2, "original-in", "broker-b", transferId = "original")
        val firstOut = event(LedgerType.TRANSFER_OUT, "-40", 3, "first-out", "broker-b",
            transferId = "correction-1", reversesTransferId = "original")
        val firstIn = event(LedgerType.TRANSFER_IN, "40", 3, "first-in", "broker-a",
            transferId = "correction-1", reversesTransferId = "original")
        val secondOut = event(LedgerType.TRANSFER_OUT, "-40", 4, "second-out", "broker-b",
            transferId = "correction-2", reversesTransferId = "original")
        val secondIn = event(LedgerType.TRANSFER_IN, "40", 4, "second-in", "broker-a",
            transferId = "correction-2", reversesTransferId = "original")
        assertLedgerRejected { LedgerProjector.project(listOf(originalOut, originalIn, firstOut, firstIn, secondOut, secondIn)) }
    }

    @Test fun rejectsTransferCorrectionThatDoesNotReverseAccountsAndAmounts() {
        val originalOut = event(LedgerType.TRANSFER_OUT, "-40", 2, "original-out", "broker-a", transferId = "original")
        val originalIn = event(LedgerType.TRANSFER_IN, "40", 2, "original-in", "broker-b", transferId = "original")
        val correctionOut = event(LedgerType.TRANSFER_OUT, "-30", 3, "correction-out", "broker-c",
            transferId = "correction", reversesTransferId = "original")
        val correctionIn = event(LedgerType.TRANSFER_IN, "30", 3, "correction-in", "broker-a",
            transferId = "correction", reversesTransferId = "original")
        assertLedgerRejected { LedgerProjector.project(listOf(originalOut, originalIn, correctionOut, correctionIn)) }
    }

    @Test fun rejectsTransferCorrectionWhenDestinationAccountHasSpentTheCash() {
        val originalOut = event(LedgerType.TRANSFER_OUT, "-40", 2, "original-out", "broker-a", transferId = "original")
        val originalIn = event(LedgerType.TRANSFER_IN, "40", 2, "original-in", "broker-b", transferId = "original")
        val spend = event(LedgerType.WITHDRAWAL, "-25", 3, "spend", "broker-b")
        val correctionOut = event(LedgerType.TRANSFER_OUT, "-40", 4, "correction-out", "broker-b",
            transferId = "correction", reversesTransferId = "original")
        val correctionIn = event(LedgerType.TRANSFER_IN, "40", 4, "correction-in", "broker-a",
            transferId = "correction", reversesTransferId = "original")
        assertLedgerRejected { LedgerProjector.project(listOf(
            event(LedgerType.DEPOSIT, "40", 1, "deposit", "broker-a"),
            originalOut, originalIn, spend, correctionOut, correctionIn
        )) }
    }


    @Test fun rejectsTransferCorrectionWithUnknownOriginalTransfer() {
        val correctionOut = event(LedgerType.TRANSFER_OUT, "-40", 3, "correction-out", "broker-b",
            transferId = "correction", reversesTransferId = "missing")
        val correctionIn = event(LedgerType.TRANSFER_IN, "40", 3, "correction-in", "broker-a",
            transferId = "correction", reversesTransferId = "missing")
        assertLedgerRejected { LedgerProjector.project(listOf(correctionOut, correctionIn)) }
    }

    @Test fun rejectsTransferCorrectionThatTargetsAnotherCorrection() {
        val originalOut = event(LedgerType.TRANSFER_OUT, "-40", 2, "original-out", "broker-a", transferId = "original")
        val originalIn = event(LedgerType.TRANSFER_IN, "40", 2, "original-in", "broker-b", transferId = "original")
        val firstOut = event(LedgerType.TRANSFER_OUT, "-40", 3, "first-out", "broker-b",
            transferId = "correction-1", reversesTransferId = "original")
        val firstIn = event(LedgerType.TRANSFER_IN, "40", 3, "first-in", "broker-a",
            transferId = "correction-1", reversesTransferId = "original")
        val secondOut = event(LedgerType.TRANSFER_OUT, "-40", 4, "second-out", "broker-a",
            transferId = "correction-2", reversesTransferId = "correction-1")
        val secondIn = event(LedgerType.TRANSFER_IN, "40", 4, "second-in", "broker-b",
            transferId = "correction-2", reversesTransferId = "correction-1")
        assertLedgerRejected {
            LedgerProjector.project(listOf(originalOut, originalIn, firstOut, firstIn, secondOut, secondIn))
        }
    }

    @Test fun rejectsTransferCorrectionLegsWithDifferentOriginalTargets() {
        val originalOut = event(LedgerType.TRANSFER_OUT, "-40", 2, "original-out", "broker-a", transferId = "original")
        val originalIn = event(LedgerType.TRANSFER_IN, "40", 2, "original-in", "broker-b", transferId = "original")
        val correctionOut = event(LedgerType.TRANSFER_OUT, "-40", 3, "correction-out", "broker-b",
            transferId = "correction", reversesTransferId = "original")
        val correctionIn = event(LedgerType.TRANSFER_IN, "40", 3, "correction-in", "broker-a",
            transferId = "correction", reversesTransferId = "another-transfer")
        assertLedgerRejected {
            LedgerProjector.project(listOf(originalOut, originalIn, correctionOut, correctionIn))
        }
    }

    @Test fun rejectsTransferCorrectionThatPredatesOriginalTransfer() {
        val originalOut = event(LedgerType.TRANSFER_OUT, "-40", 10, "original-out", "broker-a", transferId = "original")
        val originalIn = event(LedgerType.TRANSFER_IN, "40", 10, "original-in", "broker-b", transferId = "original")
        val correctionOut = event(LedgerType.TRANSFER_OUT, "-40", 9, "correction-out", "broker-b",
            transferId = "correction", reversesTransferId = "original")
        val correctionIn = event(LedgerType.TRANSFER_IN, "40", 9, "correction-in", "broker-a",
            transferId = "correction", reversesTransferId = "original")
        assertLedgerRejected {
            LedgerProjector.project(listOf(originalOut, originalIn, correctionOut, correctionIn))
        }
    }


    @Test fun rejectsBuyWhenAnotherBrokerAccountHasEnoughCash() {
        assertLedgerRejected {
            LedgerProjector.projectDetailed(listOf(
                event(LedgerType.DEPOSIT, "100", 1, "deposit-b", account = "broker-b"),
                event(LedgerType.BUY, "-10", 2, "buy-a", account = "broker-a",
                    instrument = "ABC", quantity = "1", price = "10")
            ))
        }
    }

    @Test fun rejectsWithdrawalWhenAnotherBrokerAccountHasEnoughCash() {
        assertLedgerRejected {
            LedgerProjector.projectDetailed(listOf(
                event(LedgerType.DEPOSIT, "100", 1, "deposit-b", account = "broker-b"),
                event(LedgerType.WITHDRAWAL, "-10", 2, "withdrawal-a", account = "broker-a")
            ))
        }
    }

    @Test fun rejectsSaleWhenAnotherBrokerAccountOwnsTheInstrument() {
        assertLedgerRejected {
            LedgerProjector.projectDetailed(listOf(
                event(LedgerType.DEPOSIT, "100", 1, "deposit-b", account = "broker-b"),
                event(LedgerType.BUY, "-10", 2, "buy-b", account = "broker-b",
                    instrument = "ABC", quantity = "1", price = "10"),
                event(LedgerType.SELL, "10", 3, "sell-a", account = "broker-a",
                    instrument = "ABC", quantity = "1", price = "10")
            ))
        }
    }

    private fun assertLedgerRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected LedgerException")
        } catch (_: LedgerException) {
            // Expected.
        }
    }

    @Test fun reconcilesAccountPortfolioAndLegacyCashIndependentlyPerCurrency() {
        val projection = LedgerProjector.projectDetailed(listOf(
            event(LedgerType.DEPOSIT, "125.50", 1, "eur-account", account = "broker-eur"),
            event(LedgerType.DEPOSIT, "80.25", 2, "usd-account", account = "broker-usd").copy(currency = "USD"),
            event(LedgerType.DEPOSIT, "20", 3, "eur-portfolio", attribution = AccountAttribution.PORTFOLIO),
            event(LedgerType.DEPOSIT, "5.75", 4, "usd-legacy", attribution = AccountAttribution.LEGACY_UNATTRIBUTED).copy(currency = "USD")
        ))

        assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(d("145.50")))
        assertEquals(0, projection.consolidated.cashByCurrency.getValue("USD").compareTo(d("86.00")))
        assertEquals(0, projection.accounts.getValue("broker-eur").cashByCurrency.getValue("EUR").compareTo(d("125.50")))
        assertEquals(0, projection.accounts.getValue("broker-usd").cashByCurrency.getValue("USD").compareTo(d("80.25")))
        assertEquals(0, projection.cashByCurrencyAtPortfolioLevel.getValue("EUR").compareTo(d("20")))
        assertEquals(0, projection.cashByCurrencyLegacyUnattributed.getValue("USD").compareTo(d("5.75")))
    }


}
