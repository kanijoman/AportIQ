package com.aportiq.app

import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.InstrumentEntity
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.ListingEntity
import com.aportiq.core.data.PortfolioEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PortfolioOperationUseCaseTest {
    private val portfolio = PortfolioEntity("portfolio-1", "Primary", "EUR", 1L)
    private val source = BrokerAccountEntity("account-a", "MANUAL", "Manual")
    private val target = BrokerAccountEntity("account-b", "MANUAL", "Secondary")
    private val instrument = InstrumentEntity("instrument-1", "ABC", "Example equity", "USD", "EQUITY")
    private val listing = ListingEntity(
        id = "listing-1",
        instrumentId = instrument.id,
        mic = "XNAS",
        localSymbol = "ABC",
        tradingCurrency = "USD",
        timezone = "America/New_York",
        calendarId = "XNAS",
        status = "ACTIVE"
    )

    @Test
    fun buyUsesListingCurrencyAndPersistsAccountAndListingIdentity() = runBlocking {
        val gateway = RecordingGateway()
        useCase(gateway).execute(request(
            eventType = "BUY",
            quantity = "2",
            unitPrice = "50",
            fee = "1",
            selectedInstrument = instrument,
            selectedListing = listing
        ))

        val event = gateway.events.single()
        assertEquals("BUY", event.type)
        assertEquals("USD", event.currency)
        assertEquals("-101", event.cashAmount)
        assertEquals("2", event.quantity)
        assertEquals("50", event.unitPrice)
        assertEquals("1", event.fee)
        assertEquals(source.id, event.brokerAccountId)
        assertEquals(instrument.id, event.instrumentId)
        assertEquals(listing.id, event.listingId)
        assertEquals("ACCOUNT", event.accountAttribution)
        assertEquals(1234L, event.occurredAtEpochMillis)
    }

    @Test
    fun sellCalculatesNetCashAfterCommission() = runBlocking {
        val gateway = RecordingGateway()
        useCase(gateway).execute(request(
            eventType = "SELL",
            quantity = "2",
            unitPrice = "60",
            fee = "1",
            selectedInstrument = instrument,
            selectedListing = listing
        ))

        assertEquals("119", gateway.events.single().cashAmount)
        assertEquals("USD", gateway.events.single().currency)
    }

    @Test
    fun transferCreatesBalancedLinkedLegsForTheSelectedAccounts() = runBlocking {
        val gateway = RecordingGateway()
        useCase(gateway).execute(request(
            eventType = "TRANSFER",
            cashFlowCurrency = "EUR",
            transferSourceAccountId = source.id,
            transferTargetAccountId = target.id,
            transferAmount = "25"
        ))

        val (outgoing, incoming) = gateway.transfers.single()
        assertEquals("TRANSFER_OUT", outgoing.type)
        assertEquals("TRANSFER_IN", incoming.type)
        assertEquals("-25", outgoing.cashAmount)
        assertEquals("25", incoming.cashAmount)
        assertEquals("EUR", outgoing.currency)
        assertEquals(outgoing.currency, incoming.currency)
        assertEquals(source.id, outgoing.brokerAccountId)
        assertEquals(target.id, incoming.brokerAccountId)
        assertEquals(outgoing.transferId, incoming.transferId)
        org.junit.Assert.assertNotEquals(outgoing.id, incoming.id)
        assertEquals(outgoing.occurredAtEpochMillis, incoming.occurredAtEpochMillis)
    }

    @Test
    fun invalidTransferDoesNotReachPersistenceGateway() {
        val gateway = RecordingGateway()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                useCase(gateway).execute(request(
                    eventType = "TRANSFER",
                    transferSourceAccountId = source.id,
                    transferTargetAccountId = source.id,
                    transferAmount = "25"
                ))
            }
        }
        assertEquals(0, gateway.transfers.size)
    }

    @Test
    fun portfolioLevelDepositDoesNotInventAnAccountAttribution() = runBlocking {
        val gateway = RecordingGateway()
        useCase(gateway).execute(request(
            eventType = "DEPOSIT",
            cashFlow = "100",
            cashFlowAttribution = "PORTFOLIO",
            operationAccountId = null
        ))

        val event = gateway.events.single()
        assertEquals("EUR", event.currency)
        assertEquals("100", event.cashAmount)
        assertEquals("PORTFOLIO", event.accountAttribution)
        assertNull(event.brokerAccountId)
    }

    private fun useCase(gateway: RecordingGateway): PortfolioOperationUseCase {
        var nextId = 0
        return PortfolioOperationUseCase(
            gateway = gateway,
            nowMillis = { 1234L },
            newId = { "generated-id-" + (++nextId) }
        )
    }

    private fun request(
        eventType: String,
        cashFlowCurrency: String = "EUR",
        cashFlow: String = "",
        quantity: String = "",
        unitPrice: String = "",
        fee: String = "0",
        cashFlowAttribution: String = "ACCOUNT",
        operationAccountId: String? = source.id,
        brokerAccounts: List<BrokerAccountEntity> = listOf(source, target),
        selectedInstrument: InstrumentEntity? = null,
        selectedListing: ListingEntity? = null,
        transferSourceAccountId: String? = null,
        transferTargetAccountId: String? = null,
        transferAmount: String = ""
    ) = RecordPortfolioOperationRequest(
        portfolio = portfolio,
        eventType = eventType,
        cashFlowCurrency = cashFlowCurrency,
        cashFlow = cashFlow,
        quantity = quantity,
        unitPrice = unitPrice,
        fee = fee,
        cashFlowAttribution = cashFlowAttribution,
        operationAccountId = operationAccountId,
        brokerAccounts = brokerAccounts,
        selectedInstrument = selectedInstrument,
        selectedListing = selectedListing,
        transferSourceAccountId = transferSourceAccountId,
        transferTargetAccountId = transferTargetAccountId,
        transferAmount = transferAmount
    )

    private class RecordingGateway : PortfolioOperationGateway {
        val events = mutableListOf<LedgerEventEntity>()
        val transfers = mutableListOf<Pair<LedgerEventEntity, LedgerEventEntity>>()

        override suspend fun appendEvent(event: LedgerEventEntity) {
            events += event
        }

        override suspend fun appendTransfer(outgoing: LedgerEventEntity, incoming: LedgerEventEntity) {
            transfers += outgoing to incoming
        }
    }
}
