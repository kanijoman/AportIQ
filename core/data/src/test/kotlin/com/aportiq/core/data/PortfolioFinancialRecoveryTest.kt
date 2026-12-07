package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.InstrumentReference
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ListingStatus
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioFinancialRecoveryTest {

    @Test
    fun buySellAndTransferCorrectionRemainConsistentAfterDatabaseReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "aportiq-recovery-${UUID.randomUUID()}.db"
        context.deleteDatabase(databaseName)
        var database = openDatabase(context, databaseName)

        try {
            var repository = PortfolioRepository(database.portfolioDao())
            repository.createPortfolio("Recovery journey", "EUR")
            val portfolio = repository.observePortfolios().first().single()
            val sourceAccountId = repository.ensureManualBrokerAccount(portfolio.id)
            val destinationAccount = repository.createManualBrokerAccount(portfolio.id, "Secondary")
            val instrument = InstrumentReference(
                id = "recovery-instrument",
                name = "Recovery Inc.",
                instrumentType = "EQUITY"
            )
            val listing = Listing(
                id = "recovery-listing",
                instrumentId = instrument.id,
                mic = "XNAS",
                localSymbol = "RCV",
                tradingCurrency = "USD",
                timezone = "America/New_York",
                calendarId = "XNAS",
                status = ListingStatus.ACTIVE
            )
            repository.createInstrumentWithListing(instrument, listing)

            repository.appendEvent(
                cashEvent(
                    id = "deposit-usd",
                    portfolioId = portfolio.id,
                    accountId = sourceAccountId,
                    type = "DEPOSIT",
                    currency = "USD",
                    amount = "200",
                    timestamp = 1
                )
            )
            repository.appendEvent(
                tradeEvent(
                    id = "buy-recovery",
                    portfolioId = portfolio.id,
                    accountId = sourceAccountId,
                    instrumentId = instrument.id,
                    listingId = listing.id,
                    type = "BUY",
                    quantity = "2",
                    price = "50",
                    fee = "1",
                    cashAmount = "-101",
                    timestamp = 2
                )
            )
            repository.appendEvent(
                tradeEvent(
                    id = "sell-recovery",
                    portfolioId = portfolio.id,
                    accountId = sourceAccountId,
                    instrumentId = instrument.id,
                    listingId = listing.id,
                    type = "SELL",
                    quantity = "1",
                    price = "60",
                    fee = "1",
                    cashAmount = "59",
                    timestamp = 3
                )
            )
            repository.appendEvent(
                cashEvent(
                    id = "deposit-eur",
                    portfolioId = portfolio.id,
                    accountId = sourceAccountId,
                    type = "DEPOSIT",
                    currency = "EUR",
                    amount = "100",
                    timestamp = 4
                )
            )
            repository.appendTransfer(
                transferLeg(
                    id = "transfer-out",
                    portfolioId = portfolio.id,
                    accountId = sourceAccountId,
                    type = "TRANSFER_OUT",
                    amount = "-40",
                    timestamp = 5,
                    transferId = "recovery-transfer"
                ),
                transferLeg(
                    id = "transfer-in",
                    portfolioId = portfolio.id,
                    accountId = destinationAccount.id,
                    type = "TRANSFER_IN",
                    amount = "40",
                    timestamp = 5,
                    transferId = "recovery-transfer"
                )
            )
            repository.correctTransfer(portfolio.id, "recovery-transfer")

            val beforeClose = repository.ledgerEvents(portfolio.id)
            assertEquals(8, beforeClose.size)
            assertEquals(
                listOf("deposit-usd", "buy-recovery", "sell-recovery", "deposit-eur"),
                beforeClose.take(4).map { it.id }
            )
            assertEquals(2, beforeClose.count { it.reversesTransferId == "recovery-transfer" })

            database.close()
            database = openDatabase(context, databaseName)
            repository = PortfolioRepository(database.portfolioDao())

            val recoveredPortfolio = repository.observePortfolios().first().single()
            assertEquals(portfolio.id, recoveredPortfolio.id)
            assertEquals("EUR", recoveredPortfolio.baseCurrency)
            assertEquals(
                listOf("Manual", "Secondary"),
                repository.brokerAccounts(portfolio.id).map { it.displayName }.sorted()
            )

            val recoveredEvents = repository.ledgerEvents(portfolio.id)
            assertEquals(beforeClose, recoveredEvents)
            val recoveredProjection = project(recoveredEvents)

            val source = recoveredProjection.accounts.getValue(sourceAccountId)
            val destination = recoveredProjection.accounts.getValue(destinationAccount.id)
            assertMoney("158", source.cashByCurrency.getValue("USD"))
            assertMoney("100", source.cashByCurrency.getValue("EUR"))
            assertMoney("0", destination.cashByCurrency.getValue("EUR"))
            assertMoney("158", recoveredProjection.consolidated.cashByCurrency.getValue("USD"))
            assertMoney("100", recoveredProjection.consolidated.cashByCurrency.getValue("EUR"))

            val positionKey = "listing:${listing.id}"
            val recoveredPosition = source.positions.getValue(positionKey)
            assertEquals(instrument.id, recoveredPosition.instrumentId)
            assertEquals(listing.id, recoveredPosition.listingId)
            assertEquals("USD", recoveredPosition.currency)
            assertMoney("1", recoveredPosition.quantity)
            assertMoney("50.5", recoveredPosition.averageCost)
            assertEquals(1, recoveredProjection.consolidated.positions.getValue(positionKey).quantity.compareTo(BigDecimal.ONE))
                .also { assertEquals(0, it) }

            val originalTransfer = recoveredEvents.filter { it.transferId == "recovery-transfer" }
            val correction = recoveredEvents.filter { it.reversesTransferId == "recovery-transfer" }
            assertEquals(2, originalTransfer.size)
            assertEquals(2, correction.size)
            assertEquals(1, correction.map { it.transferId }.distinct().size)
            assertTrue(correction.all { it.transferId != "recovery-transfer" })
        } finally {
            database.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun rejectedWithdrawalAfterReopenDoesNotChangePersistedLedgerOrCash() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "aportiq-recovery-rejection-${UUID.randomUUID()}.db"
        context.deleteDatabase(databaseName)
        var database = openDatabase(context, databaseName)

        try {
            var repository = PortfolioRepository(database.portfolioDao())
            repository.createPortfolio("Recovery rejection", "EUR")
            val portfolio = repository.observePortfolios().first().single()
            val accountId = repository.ensureManualBrokerAccount(portfolio.id)
            repository.appendEvent(
                cashEvent(
                    id = "recovery-deposit",
                    portfolioId = portfolio.id,
                    accountId = accountId,
                    type = "DEPOSIT",
                    currency = "EUR",
                    amount = "10",
                    timestamp = 1
                )
            )
            val beforeClose = repository.ledgerEvents(portfolio.id)

            database.close()
            database = openDatabase(context, databaseName)
            repository = PortfolioRepository(database.portfolioDao())

            try {
                repository.appendEvent(
                    cashEvent(
                        id = "rejected-withdrawal",
                        portfolioId = portfolio.id,
                        accountId = accountId,
                        type = "WITHDRAWAL",
                        currency = "EUR",
                        amount = "-11",
                        timestamp = 2
                    )
                )
                throw AssertionError("Expected overdrawn withdrawal to be rejected after recovery")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("Insufficient cash"))
            }

            val afterRejection = repository.ledgerEvents(portfolio.id)
            assertEquals(beforeClose, afterRejection)
            assertEquals(listOf("recovery-deposit"), afterRejection.map { it.id })
            val projection = project(afterRejection)
            assertMoney("10", projection.accounts.getValue(accountId).cashByCurrency.getValue("EUR"))
            assertMoney("10", projection.consolidated.cashByCurrency.getValue("EUR"))
        } finally {
            database.close()
            context.deleteDatabase(databaseName)
        }
    }

    private fun openDatabase(context: Context, name: String): PortfolioDatabase =
        Room.databaseBuilder(context, PortfolioDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()

    private fun cashEvent(
        id: String,
        portfolioId: String,
        accountId: String,
        type: String,
        currency: String,
        amount: String,
        timestamp: Long
    ) = LedgerEventEntity(
        id = id,
        portfolioId = portfolioId,
        instrumentId = null,
        type = type,
        currency = currency,
        quantity = "0",
        unitPrice = "0",
        fee = "0",
        cashAmount = amount,
        occurredAtEpochMillis = timestamp,
        brokerAccountId = accountId,
        accountAttribution = "ACCOUNT"
    )

    private fun tradeEvent(
        id: String,
        portfolioId: String,
        accountId: String,
        instrumentId: String,
        listingId: String,
        type: String,
        quantity: String,
        price: String,
        fee: String,
        cashAmount: String,
        timestamp: Long
    ) = LedgerEventEntity(
        id = id,
        portfolioId = portfolioId,
        instrumentId = instrumentId,
        type = type,
        currency = "USD",
        quantity = quantity,
        unitPrice = price,
        fee = fee,
        cashAmount = cashAmount,
        occurredAtEpochMillis = timestamp,
        brokerAccountId = accountId,
        accountAttribution = "ACCOUNT",
        listingId = listingId
    )

    private fun transferLeg(
        id: String,
        portfolioId: String,
        accountId: String,
        type: String,
        amount: String,
        timestamp: Long,
        transferId: String
    ) = LedgerEventEntity(
        id = id,
        portfolioId = portfolioId,
        instrumentId = null,
        type = type,
        currency = "EUR",
        quantity = "0",
        unitPrice = "0",
        fee = "0",
        cashAmount = amount,
        occurredAtEpochMillis = timestamp,
        brokerAccountId = accountId,
        accountAttribution = "ACCOUNT",
        transferId = transferId
    )

    private fun project(rows: List<LedgerEventEntity>) =
        LedgerProjector.projectDetailed(rows.map { row ->
            LedgerEvent(
                type = LedgerType.valueOf(row.type),
                currency = row.currency,
                cashAmount = BigDecimal(row.cashAmount),
                instrumentId = row.instrumentId,
                quantity = BigDecimal(row.quantity),
                unitPrice = BigDecimal(row.unitPrice),
                fee = BigDecimal(row.fee),
                occurredAtEpochMillis = row.occurredAtEpochMillis,
                id = row.id,
                reversesEventId = row.reversesEventId,
                brokerAccountId = row.brokerAccountId,
                accountAttribution = AccountAttribution.valueOf(row.accountAttribution),
                transferId = row.transferId,
                reversesTransferId = row.reversesTransferId,
                listingId = row.listingId
            )
        })

    private fun assertMoney(expected: String, actual: BigDecimal) {
        assertEquals(0, BigDecimal(expected).compareTo(actual))
    }
}
