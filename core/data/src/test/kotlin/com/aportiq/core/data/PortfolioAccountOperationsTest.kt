package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioAccountOperationsTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var repository: PortfolioRepository
    private lateinit var portfolioId: String

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = PortfolioRepository(database.portfolioDao())
        repository.createPortfolio("Operativa", "EUR")
        portfolioId = repository.observePortfolios().first().single().id
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun createsManualAccountsAndKeepsReservedManualAccountIdempotent() = runBlocking {
        val manualId = repository.ensureManualBrokerAccount(portfolioId)
        val secondManualId = repository.ensureManualBrokerAccount(portfolioId)
        val broker = repository.createManualBrokerAccount(portfolioId, "Broker A")

        assertEquals(manualId, secondManualId)
        assertNotEquals(manualId, broker.id)
        assertEquals(
            listOf("Broker A", "Manual"),
            repository.brokerAccounts(portfolioId).map { it.displayName }
        )
    }

    @Test
    fun transferChangesAccountCashButPreservesConsolidatedCash() = runBlocking {
        val source = repository.createManualBrokerAccount(portfolioId, "Origen")
        val target = repository.createManualBrokerAccount(portfolioId, "Destino")
        repository.appendEvent(
            LedgerEventEntity(
                id = "deposit-source",
                portfolioId = portfolioId,
                instrumentId = null,
                type = "DEPOSIT",
                currency = "EUR",
                quantity = "0",
                unitPrice = "0",
                fee = "0",
                cashAmount = "100",
                occurredAtEpochMillis = 1,
                brokerAccountId = source.id,
                accountAttribution = "ACCOUNT"
            )
        )
        val transferId = "transfer-test"
        repository.appendTransfer(
            transferLeg("out", "TRANSFER_OUT", source.id, "-40", transferId, 2),
            transferLeg("in", "TRANSFER_IN", target.id, "40", transferId, 2)
        )

        val events = repository.ledgerEvents(portfolioId).map { it.toDomain() }
        val projection = LedgerProjector.projectDetailed(events)
        assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(BigDecimal("100")))
        assertEquals(0, projection.accounts.getValue(source.id).cashByCurrency.getValue("EUR").compareTo(BigDecimal("60")))
        assertEquals(0, projection.accounts.getValue(target.id).cashByCurrency.getValue("EUR").compareTo(BigDecimal("40")))
        assertTrue(events.filter { it.transferId == transferId }.size == 2)
    }

    @Test
    fun insufficientTransferPersistsNeitherLeg() = runBlocking {
        val source = repository.createManualBrokerAccount(portfolioId, "Origen")
        val target = repository.createManualBrokerAccount(portfolioId, "Destino")
        repository.appendEvent(
            LedgerEventEntity(
                id = "small-deposit",
                portfolioId = portfolioId,
                instrumentId = null,
                type = "DEPOSIT",
                currency = "EUR",
                quantity = "0",
                unitPrice = "0",
                fee = "0",
                cashAmount = "10",
                occurredAtEpochMillis = 1,
                brokerAccountId = source.id,
                accountAttribution = "ACCOUNT"
            )
        )

        try {
            repository.appendTransfer(
                transferLeg("failed-out", "TRANSFER_OUT", source.id, "-20", "failed-transfer", 2),
                transferLeg("failed-in", "TRANSFER_IN", target.id, "20", "failed-transfer", 2)
            )
            throw AssertionError("Expected insufficient account cash rejection")
        } catch (_: IllegalArgumentException) {
            // Expected: the complete projection rejects the transfer before either insert.
        }

        val rows = repository.ledgerEvents(portfolioId)
        assertEquals(listOf("small-deposit"), rows.map { it.id })
    }

    private fun transferLeg(
        id: String,
        type: String,
        accountId: String,
        amount: String,
        transferId: String,
        timestamp: Long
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

    private fun LedgerEventEntity.toDomain() = LedgerEvent(
        type = LedgerType.valueOf(type),
        currency = currency,
        cashAmount = BigDecimal(cashAmount),
        instrumentId = instrumentId,
        quantity = BigDecimal(quantity),
        unitPrice = BigDecimal(unitPrice),
        fee = BigDecimal(fee),
        occurredAtEpochMillis = occurredAtEpochMillis,
        id = id,
        reversesEventId = reversesEventId,
        brokerAccountId = brokerAccountId,
        accountAttribution = AccountAttribution.valueOf(accountAttribution),
        transferId = transferId,
        reversesTransferId = reversesTransferId
    )
}
