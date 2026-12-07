package com.aportiq.app

import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.InstrumentEntity
import com.aportiq.core.data.ListingEntity
import com.aportiq.core.data.PortfolioEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortfolioScreenStateTest {
    private val firstPortfolio = PortfolioEntity("portfolio-1", "Primary", "EUR", 1L)
    private val secondPortfolio = PortfolioEntity("portfolio-2", "Secondary", "USD", 2L)
    private val account = BrokerAccountEntity("account-1", "MANUAL", "Manual")
    private val instrument = InstrumentEntity("instrument-1", "ABC", "Example", "USD", "EQUITY")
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
    fun selectingAnotherPortfolioClearsPortfolioScopedSelectionsAndSummaries() {
        val current = PortfolioScreenState(
            portfolios = listOf(firstPortfolio, secondPortfolio),
            selectedPortfolio = firstPortfolio,
            brokerAccounts = listOf(account),
            selectedAccountId = account.id,
            operationAccountId = account.id,
            transferSourceAccountId = account.id,
            transferTargetAccountId = "account-2",
            ledgerSummary = "old portfolio ledger",
            accountLedgerSummary = "old account ledger",
            correctableTransfers = emptyList()
        )

        val selected = current.selectingPortfolio(secondPortfolio)

        assertEquals(secondPortfolio, selected.selectedPortfolio)
        assertNull(selected.selectedAccountId)
        assertEquals(emptyList<BrokerAccountEntity>(), selected.brokerAccounts)
        assertNull(selected.operationAccountId)
        assertNull(selected.transferSourceAccountId)
        assertNull(selected.transferTargetAccountId)
        assertEquals("Cargando libro contable…", selected.ledgerSummary)
        assertEquals("Selecciona una cuenta para consultar sus movimientos.", selected.accountLedgerSummary)
    }

    @Test
    fun selectingInstrumentClearsListingSelectionAndStaleListings() {
        val current = PortfolioScreenState(
            instruments = listOf(instrument),
            selectedInstrumentId = instrument.id,
            listings = listOf(listing),
            selectedListingId = listing.id
        )

        val selected = current.selectingInstrument(null)

        assertNull(selected.selectedInstrumentId)
        assertNull(selected.selectedListingId)
        assertEquals(emptyList<ListingEntity>(), selected.listings)
    }

    @Test
    fun selectingAccountFilterChangesOnlyTheLedgerFilter() {
        val current = PortfolioScreenState(
            selectedPortfolio = firstPortfolio,
            brokerAccounts = listOf(account),
            selectedAccountId = null,
            operationAccountId = account.id,
            transferSourceAccountId = account.id,
            ledgerSummary = "consolidated",
            accountLedgerSummary = "all movements"
        )

        val selected = current.selectingAccount(account.id)

        assertEquals(account.id, selected.selectedAccountId)
        assertEquals(firstPortfolio, selected.selectedPortfolio)
        assertEquals(account.id, selected.operationAccountId)
        assertEquals(account.id, selected.transferSourceAccountId)
        assertEquals("consolidated", selected.ledgerSummary)
        assertEquals("all movements", selected.accountLedgerSummary)
    }
}
