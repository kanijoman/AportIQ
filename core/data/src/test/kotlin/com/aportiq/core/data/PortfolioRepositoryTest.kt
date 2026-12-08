package com.aportiq.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerException
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.InstrumentReference
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ListingStatus
import com.aportiq.core.domain.LedgerType
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortfolioRepositoryTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var repository: PortfolioRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = PortfolioRepository(database.portfolioDao())
    }

    @After
    fun tearDown() { database.close() }

    @Test
    fun rejectsOverdrawnWithdrawalCrossAccountBuyAndUnownedSellWithoutPartialPersistence() = runBlocking {
        repository.createPortfolio("Rejected account flows", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val manualAccountId = repository.ensureManualBrokerAccount(portfolio.id)
        val secondaryAccount = repository.createManualBrokerAccount(portfolio.id, "Secondary")
        val dao = database.portfolioDao()

        dao.insertInstrument(
            InstrumentEntity("rejected-instrument", "RJF", "Rejected-flow equity", "USD", "EQUITY")
        )
        dao.insertListing(
            ListingEntity(
                id = "rejected-listing",
                instrumentId = "rejected-instrument",
                mic = "XNAS",
                localSymbol = "RJF",
                tradingCurrency = "USD",
                timezone = "America/New_York",
                calendarId = "XNAS",
                status = "ACTIVE"
            )
        )

        fun cashEvent(
            id: String,
            type: String,
            currency: String,
            amount: String,
            accountId: String,
            timestamp: Long
        ) = LedgerEventEntity(
            id = id,
            portfolioId = portfolio.id,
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

        repository.appendEvent(cashEvent("fund-usd", "DEPOSIT", "USD", "200", manualAccountId, 1))
        repository.appendEvent(cashEvent("fund-eur", "DEPOSIT", "EUR", "10", manualAccountId, 2))
        val fundedIds = listOf("fund-usd", "fund-eur")

        suspend fun assertRejectedWithoutPersistence(
            event: LedgerEventEntity,
            expectedReason: String
        ) {
            try {
                repository.appendEvent(event)
                fail("Expected rejection: $expectedReason")
            } catch (failure: LedgerException) {
                assertEquals(expectedReason, failure.message)
            }
            assertEquals(fundedIds, repository.ledgerEvents(portfolio.id).map { it.id })
        }

        assertRejectedWithoutPersistence(
            cashEvent("overdrawn-withdrawal", "WITHDRAWAL", "EUR", "-11", manualAccountId, 3),
            "Insufficient cash for withdrawal"
        )

        assertRejectedWithoutPersistence(
            LedgerEventEntity(
                id = "unfunded-account-buy",
                portfolioId = portfolio.id,
                instrumentId = "rejected-instrument",
                type = "BUY",
                currency = "USD",
                quantity = "1",
                unitPrice = "50",
                fee = "0",
                cashAmount = "-50",
                occurredAtEpochMillis = 4,
                brokerAccountId = secondaryAccount.id,
                accountAttribution = "ACCOUNT",
                listingId = "rejected-listing"
            ),
            "Insufficient cash"
        )

        assertRejectedWithoutPersistence(
            LedgerEventEntity(
                id = "unowned-account-sell",
                portfolioId = portfolio.id,
                instrumentId = "rejected-instrument",
                type = "SELL",
                currency = "USD",
                quantity = "1",
                unitPrice = "50",
                fee = "0",
                cashAmount = "50",
                occurredAtEpochMillis = 5,
                brokerAccountId = manualAccountId,
                accountAttribution = "ACCOUNT",
                listingId = "rejected-listing"
            ),
            "Cannot sell an unowned instrument listing"
        )

        val persisted = repository.ledgerEvents(portfolio.id)
        assertEquals(fundedIds, persisted.map { it.id })
        val projection = LedgerProjector.projectDetailed(persisted.map { row ->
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
        assertEquals(0, BigDecimal("200").compareTo(projection.accounts.getValue(manualAccountId).cashByCurrency.getValue("USD")))
        assertEquals(0, BigDecimal("10").compareTo(projection.accounts.getValue(manualAccountId).cashByCurrency.getValue("EUR")))
        assertTrue(repository.ledgerEventsForAccount(portfolio.id, secondaryAccount.id).isEmpty())
        assertEquals(0, projection.consolidated.positions.size)
        assertEquals(0, BigDecimal("200").compareTo(projection.consolidated.cashByCurrency.getValue("USD")))
        assertEquals(0, BigDecimal("10").compareTo(projection.consolidated.cashByCurrency.getValue("EUR")))
    }

    @Test fun persistsPortfolioAndLedgerEvents() = runBlocking {
        repository.createPortfolio("Largo plazo", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val instrument = repository.getOrCreateInstrument("abc", "EUR")
        repository.appendEvent(LedgerEventEntity("deposit-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1))
        repository.appendEvent(LedgerEventEntity("buy-1", portfolio.id, instrument.id, "BUY", "EUR", "2", "10", "1", "-21", 2))
        val persisted = repository.ledgerEvents(portfolio.id)
        assertEquals(listOf("deposit-1", "buy-1"), persisted.map { it.id })
        assertEquals("Largo plazo", portfolio.name)
        assertEquals("EUR", portfolio.baseCurrency)
    }

    @Test fun invalidEventIsRejectedAndNotPersisted() = runBlocking {
        repository.createPortfolio("Ahorro", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val instrument = repository.getOrCreateInstrument("abc", "EUR")
        repository.appendEvent(LedgerEventEntity("deposit-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "50", 1))
        try {
            repository.appendEvent(LedgerEventEntity("buy-invalid", portfolio.id, instrument.id, "BUY", "EUR", "2", "50", "0", "-100", 2))
            fail("Expected insufficient cash rejection")
        } catch (_: LedgerException) { }
        assertEquals(listOf("deposit-1"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test fun rejectsInstrumentCurrencyMismatchWithoutPersistingEvent() = runBlocking {
        repository.createPortfolio("Multidivisa", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val usdInstrument = repository.getOrCreateInstrument("USD1", "USD")
        repository.appendEvent(LedgerEventEntity("deposit-eur", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1))
        try {
            repository.appendEvent(LedgerEventEntity("buy-wrong-currency", portfolio.id, usdInstrument.id, "BUY", "EUR", "1", "10", "0", "-10", 2))
            fail("Expected instrument currency mismatch")
        } catch (_: IllegalArgumentException) { }
        assertEquals(listOf("deposit-eur"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test fun persistsCompensatingEventAndProjectsOriginalOut() = runBlocking {
        repository.createPortfolio("Correcciones", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        repository.appendEvent(LedgerEventEntity("deposit-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1))
        val original = LedgerEventEntity("deposit-2", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "25", 2)
        repository.appendEvent(original)
        repository.appendEvent(original.copy(id = "deposit-2-reversal", occurredAtEpochMillis = 3, reversesEventId = original.id))

        val events = repository.ledgerEvents(portfolio.id).map {
            com.aportiq.core.domain.LedgerEvent(
                type = com.aportiq.core.domain.LedgerType.valueOf(it.type),
                currency = it.currency,
                cashAmount = it.cashAmount.toBigDecimal(),
                instrumentId = it.instrumentId,
                quantity = it.quantity.toBigDecimal(),
                unitPrice = it.unitPrice.toBigDecimal(),
                fee = it.fee.toBigDecimal(),
                occurredAtEpochMillis = it.occurredAtEpochMillis,
                id = it.id,
                reversesEventId = it.reversesEventId
            )
        }
        val snapshot = com.aportiq.core.domain.LedgerProjector.project(events)
        assertEquals(0, snapshot.cashByCurrency["EUR"]!!.compareTo(java.math.BigDecimal("100")))
        assertEquals(listOf("deposit-1", "deposit-2", "deposit-2-reversal"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test fun rejectsReversalFromAnotherPortfolio() = runBlocking {
        repository.createPortfolio("Uno", "EUR")
        val first = repository.observePortfolios().first().single()
        repository.createPortfolio("Dos", "EUR")
        val second = repository.observePortfolios().first().first { it.id != first.id }
        val original = LedgerEventEntity("deposit-1", first.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1)
        repository.appendEvent(original)
        try {
            repository.appendEvent(original.copy(id = "foreign-reversal", portfolioId = second.id, occurredAtEpochMillis = 2, reversesEventId = original.id))
            fail("Expected cross-portfolio reversal rejection")
        } catch (_: IllegalArgumentException) { }
        assertEquals(listOf("deposit-1"), repository.ledgerEvents(first.id).map { it.id })
        assertEquals(emptyList<LedgerEventEntity>(), repository.ledgerEvents(second.id))
    }

    @Test fun rejectsSecondReversalAndDuplicateEventId() = runBlocking {
        repository.createPortfolio("Unica", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val original = LedgerEventEntity("deposit-1", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1)
        repository.appendEvent(original)
        repository.appendEvent(original.copy(id = "reversal-1", occurredAtEpochMillis = 2, reversesEventId = original.id))
        try {
            repository.appendEvent(original.copy(id = "reversal-2", occurredAtEpochMillis = 3, reversesEventId = original.id))
            fail("Expected duplicate reversal rejection")
        } catch (_: IllegalArgumentException) { }
        try {
            repository.appendEvent(original.copy(cashAmount = "1"))
            fail("Expected duplicate event ID rejection")
        } catch (_: IllegalArgumentException) { }
        assertEquals(listOf("deposit-1", "reversal-1"), repository.ledgerEvents(portfolio.id).map { it.id })
    }

    @Test fun rejectsEventsForUnknownPortfolios() = runBlocking {
        try {
            repository.appendEvent(LedgerEventEntity(UUID.randomUUID().toString(), "missing", null, "DEPOSIT", "EUR", "0", "0", "0", "10", 1))
            fail("Expected unknown portfolio rejection")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun recordsBuyAgainstAutomaticallyLinkedManualAccount() = runBlocking {
        repository.createPortfolio("Manual", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val instrument = repository.getOrCreateInstrument("abc", "EUR")
        repository.appendEvent(LedgerEventEntity("deposit-manual", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1))
        repository.appendEvent(LedgerEventEntity("buy-manual", portfolio.id, instrument.id, "BUY", "EUR", "2", "10", "0", "-20", 2))
        val buy = repository.ledgerEvents(portfolio.id).last()
        assertEquals("ACCOUNT", buy.accountAttribution)
        assertEquals("manual-${portfolio.id}", buy.brokerAccountId)
        assertEquals(true, database.portfolioDao().isBrokerAccountLinked(portfolio.id, buy.brokerAccountId!!))
    }

    @Test fun appendsTransferAsAtomicPairAndPreservesConsolidatedCash() = runBlocking {
        repository.createPortfolio("Transferencias", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val dao = database.portfolioDao()
        dao.insertBrokerAccount(BrokerAccountEntity("account-a", "TEST", "A"))
        dao.insertBrokerAccount(BrokerAccountEntity("account-b", "TEST", "B"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-a"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-b"))
        repository.appendEvent(LedgerEventEntity(
            "account-deposit", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1,
            brokerAccountId = "account-a", accountAttribution = "ACCOUNT"
        ))
        repository.appendTransfer(
            LedgerEventEntity("transfer-out", portfolio.id, null, "TRANSFER_OUT", "EUR", "0", "0", "0", "-40", 2,
                brokerAccountId = "account-a", accountAttribution = "ACCOUNT", transferId = "transfer-1"),
            LedgerEventEntity("transfer-in", portfolio.id, null, "TRANSFER_IN", "EUR", "0", "0", "0", "40", 2,
                brokerAccountId = "account-b", accountAttribution = "ACCOUNT", transferId = "transfer-1")
        )
        val rows = repository.ledgerEvents(portfolio.id)
        assertEquals(listOf("account-deposit", "transfer-out", "transfer-in"), rows.map { it.id })
        val projection = com.aportiq.core.domain.LedgerProjector.projectDetailed(rows.map {
            com.aportiq.core.domain.LedgerEvent(
                type = com.aportiq.core.domain.LedgerType.valueOf(it.type),
                currency = it.currency,
                cashAmount = it.cashAmount.toBigDecimal(),
                instrumentId = it.instrumentId,
                quantity = it.quantity.toBigDecimal(),
                unitPrice = it.unitPrice.toBigDecimal(),
                fee = it.fee.toBigDecimal(),
                occurredAtEpochMillis = it.occurredAtEpochMillis,
                id = it.id,
                reversesEventId = it.reversesEventId,
                brokerAccountId = it.brokerAccountId,
                accountAttribution = com.aportiq.core.domain.AccountAttribution.valueOf(it.accountAttribution),
                transferId = it.transferId,
                reversesTransferId = it.reversesTransferId
            )
        })
        assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(java.math.BigDecimal("100")))
        assertEquals(0, projection.accounts.getValue("account-a").cashByCurrency.getValue("EUR").compareTo(java.math.BigDecimal("60")))
        assertEquals(0, projection.accounts.getValue("account-b").cashByCurrency.getValue("EUR").compareTo(java.math.BigDecimal("40")))
    }

    @Test fun rejectsTransferWithUnlinkedAccountWithoutPersistingEitherLeg() = runBlocking {
        repository.createPortfolio("Transfer inválida", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val dao = database.portfolioDao()
        dao.insertBrokerAccount(BrokerAccountEntity("account-a", "TEST", "A"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-a"))
        val outgoing = LedgerEventEntity("transfer-out", portfolio.id, null, "TRANSFER_OUT", "EUR", "0", "0", "0", "-10", 2,
            brokerAccountId = "account-a", accountAttribution = "ACCOUNT", transferId = "transfer-bad")
        val incoming = LedgerEventEntity("transfer-in", portfolio.id, null, "TRANSFER_IN", "EUR", "0", "0", "0", "10", 2,
            brokerAccountId = "missing-account", accountAttribution = "ACCOUNT", transferId = "transfer-bad")
        try {
            repository.appendTransfer(outgoing, incoming)
            fail("Expected unlinked account rejection")
        } catch (_: IllegalArgumentException) { }
        assertEquals(emptyList<LedgerEventEntity>(), repository.ledgerEvents(portfolio.id))
    }


    @Test fun createPortfolioTrimsNameAndRejectsBlankNameOrMalformedCurrency() = runBlocking {
        repository.createPortfolio("  Largo plazo  ", "EUR")

        val persisted = repository.observePortfolios().first()
        assertEquals("Largo plazo", persisted.single().name)

        suspend fun assertRejected(name: String, currency: String) {
            try {
                repository.createPortfolio(name, currency)
                fail("Expected invalid portfolio input to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected repository validation.
            }
        }
        assertRejected("   ", "EUR")
        assertRejected("Invalid currency", "eur")
        assertRejected("Invalid currency", "EURO")

        assertEquals(listOf("Largo plazo"), repository.observePortfolios().first().map { it.name })
    }

    @Test fun getOrCreateInstrumentNormalizesSymbolAndReusesSameCurrencyIdentity() = runBlocking {
        val first = repository.getOrCreateInstrument("  aapl ", "USD")
        val same = repository.getOrCreateInstrument("AAPL", "USD")
        val differentCurrency = repository.getOrCreateInstrument("AAPL", "EUR")

        assertEquals("AAPL", first.symbol)
        assertEquals(first.id, same.id)
        assertEquals("USD", same.currency)
        org.junit.Assert.assertNotEquals(first.id, differentCurrency.id)
    }

    @Test fun createManualBrokerAccountTrimsNameAndRejectsBlankOrReservedName() = runBlocking {
        repository.createPortfolio("Accounts", "EUR")
        val portfolio = repository.observePortfolios().first().single()

        val account = repository.createManualBrokerAccount(portfolio.id, "  Broker X  ")

        assertEquals("Broker X", account.displayName)
        assertEquals(true, database.portfolioDao().isBrokerAccountLinked(portfolio.id, account.id))

        suspend fun assertRejected(name: String) {
            try {
                repository.createManualBrokerAccount(portfolio.id, name)
                fail("Expected invalid account name to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected repository validation.
            }
        }
        assertRejected(" ")
        assertRejected("Manual")
        assertRejected(" manual ")
        assertEquals(listOf("Broker X"), repository.brokerAccounts(portfolio.id).map { it.displayName })
    }

    @Test fun appendEventRejectsMalformedDecimalAndCurrencyBeforePersistence() = runBlocking {
        repository.createPortfolio("Validation", "EUR")
        val portfolio = repository.observePortfolios().first().single()

        val malformedCash = LedgerEventEntity(
            "bad-cash", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "not-a-number", 1
        )
        val malformedCurrency = LedgerEventEntity(
            "bad-currency", portfolio.id, null, "DEPOSIT", "eur", "0", "0", "0", "10", 2
        )

        listOf(malformedCash, malformedCurrency).forEach { invalid ->
            try {
                repository.appendEvent(invalid)
                fail("Expected malformed ledger event to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected validation before DAO persistence.
            }
        }

        assertEquals(emptyList<LedgerEventEntity>(), repository.ledgerEvents(portfolio.id))
    }


    @Test fun correctTransferAppendsOneInversePairAndRestoresAccountBalances() = runBlocking {
        repository.createPortfolio("Corrección transferencia", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val dao = database.portfolioDao()
        dao.insertBrokerAccount(BrokerAccountEntity("account-a", "TEST", "A"))
        dao.insertBrokerAccount(BrokerAccountEntity("account-b", "TEST", "B"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-a"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-b"))
        repository.appendEvent(LedgerEventEntity(
            "deposit-a", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1,
            brokerAccountId = "account-a", accountAttribution = "ACCOUNT"
        ))
        repository.appendTransfer(
            LedgerEventEntity("transfer-out", portfolio.id, null, "TRANSFER_OUT", "EUR", "0", "0", "0", "-40", 2,
                brokerAccountId = "account-a", accountAttribution = "ACCOUNT", transferId = "transfer-1"),
            LedgerEventEntity("transfer-in", portfolio.id, null, "TRANSFER_IN", "EUR", "0", "0", "0", "40", 2,
                brokerAccountId = "account-b", accountAttribution = "ACCOUNT", transferId = "transfer-1")
        )

        repository.correctTransfer(portfolio.id, "transfer-1")

        val rows = repository.ledgerEvents(portfolio.id)
        assertEquals(5, rows.size)
        val correction = rows.filter { it.reversesTransferId == "transfer-1" }
        assertEquals(2, correction.size)
        assertEquals(1, correction.map { it.transferId }.distinct().size)
        val projection = com.aportiq.core.domain.LedgerProjector.projectDetailed(rows.map {
            com.aportiq.core.domain.LedgerEvent(
                type = com.aportiq.core.domain.LedgerType.valueOf(it.type),
                currency = it.currency,
                cashAmount = it.cashAmount.toBigDecimal(),
                instrumentId = it.instrumentId,
                quantity = it.quantity.toBigDecimal(),
                unitPrice = it.unitPrice.toBigDecimal(),
                fee = it.fee.toBigDecimal(),
                occurredAtEpochMillis = it.occurredAtEpochMillis,
                id = it.id,
                reversesEventId = it.reversesEventId,
                brokerAccountId = it.brokerAccountId,
                accountAttribution = com.aportiq.core.domain.AccountAttribution.valueOf(it.accountAttribution),
                transferId = it.transferId,
                reversesTransferId = it.reversesTransferId
            )
        })
        assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(java.math.BigDecimal("100")))
        assertEquals(0, projection.accounts.getValue("account-a").cashByCurrency.getValue("EUR").compareTo(java.math.BigDecimal("100")))
        assertEquals(0, projection.accounts.getValue("account-b").cashByCurrency.getValue("EUR").compareTo(java.math.BigDecimal("0")))
    }

    @Test fun failedTransferCorrectionLeavesOriginalLedgerUnchangedWhenDestinationSpentCash() = runBlocking {
        repository.createPortfolio("Rollback corrección", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val dao = database.portfolioDao()
        dao.insertBrokerAccount(BrokerAccountEntity("account-a", "TEST", "A"))
        dao.insertBrokerAccount(BrokerAccountEntity("account-b", "TEST", "B"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-a"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(portfolio.id, "account-b"))
        repository.appendEvent(LedgerEventEntity(
            "deposit-a", portfolio.id, null, "DEPOSIT", "EUR", "0", "0", "0", "100", 1,
            brokerAccountId = "account-a", accountAttribution = "ACCOUNT"
        ))
        repository.appendTransfer(
            LedgerEventEntity("transfer-out", portfolio.id, null, "TRANSFER_OUT", "EUR", "0", "0", "0", "-40", 2,
                brokerAccountId = "account-a", accountAttribution = "ACCOUNT", transferId = "transfer-1"),
            LedgerEventEntity("transfer-in", portfolio.id, null, "TRANSFER_IN", "EUR", "0", "0", "0", "40", 2,
                brokerAccountId = "account-b", accountAttribution = "ACCOUNT", transferId = "transfer-1")
        )
        repository.appendEvent(LedgerEventEntity(
            "spend-b", portfolio.id, null, "WITHDRAWAL", "EUR", "0", "0", "0", "-25", 3,
            brokerAccountId = "account-b", accountAttribution = "ACCOUNT"
        ))
        val before = repository.ledgerEvents(portfolio.id)

        try {
            repository.correctTransfer(portfolio.id, "transfer-1")
            fail("Expected correction to be rejected when the destination account has spent the transferred cash")
        } catch (_: IllegalArgumentException) {
            // Expected: the inverse transfer would overdraw the destination account.
        }

        assertEquals(before, repository.ledgerEvents(portfolio.id))
        assertEquals(4, repository.ledgerEvents(portfolio.id).size)
    }

    @Test fun accountLedgerQueryIsScopedToPortfolioWhenOneBrokerAccountIsLinkedToSeveralPortfolios() = runBlocking {
        repository.createPortfolio("Portfolio uno", "EUR")
        val first = repository.observePortfolios().first().single()
        repository.createPortfolio("Portfolio dos", "EUR")
        val second = repository.observePortfolios().first().single { it.id != first.id }
        val dao = database.portfolioDao()
        dao.insertBrokerAccount(BrokerAccountEntity("shared-account", "TEST", "Shared"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(first.id, "shared-account"))
        dao.linkBrokerAccount(PortfolioBrokerAccountCrossRef(second.id, "shared-account"))
        repository.appendEvent(LedgerEventEntity(
            "first-deposit", first.id, null, "DEPOSIT", "EUR", "0", "0", "0", "10", 1,
            brokerAccountId = "shared-account", accountAttribution = "ACCOUNT"
        ))
        repository.appendEvent(LedgerEventEntity(
            "second-deposit", second.id, null, "DEPOSIT", "EUR", "0", "0", "0", "20", 1,
            brokerAccountId = "shared-account", accountAttribution = "ACCOUNT"
        ))

        assertEquals(listOf("first-deposit"), repository.ledgerEventsForAccount(first.id, "shared-account").map { it.id })
        assertEquals(listOf("second-deposit"), repository.ledgerEventsForAccount(second.id, "shared-account").map { it.id })
    }


    @Test fun accountLedgerQueryRejectsAnAccountNotLinkedToTheRequestedPortfolio() = runBlocking {
        repository.createPortfolio("Cuenta sin vínculo", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        database.portfolioDao().insertBrokerAccount(BrokerAccountEntity("unlinked-account", "TEST", "Unlinked"))

        try {
            repository.ledgerEventsForAccount(portfolio.id, "unlinked-account")
            fail("Expected account outside the portfolio relationship to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: account-level reads must honor the portfolio-account relation.
        }
    }


    @Test fun createsOneEconomicInstrumentWithAnExplicitUsdListingInsideAnEurPortfolio() = runBlocking {
        repository.createPortfolio("Cartera EUR", "EUR")
        val instrument = com.aportiq.core.domain.InstrumentReference(
            id = "economic-aapl", name = "Apple Inc.", instrumentType = "EQUITY", isin = "US0378331005"
        )
        val nasdaq = com.aportiq.core.domain.Listing(
            id = "listing-aapl-nasdaq", instrumentId = instrument.id, mic = "XNAS",
            localSymbol = "AAPL", tradingCurrency = "USD", timezone = "America/New_York",
            calendarId = "XNAS", status = com.aportiq.core.domain.ListingStatus.ACTIVE
        )

        val created = repository.createInstrumentWithListing(instrument, nasdaq)

        assertEquals(instrument.id, created.first.id)
        assertEquals("AAPL", created.first.symbol)
        assertEquals("USD", created.first.currency) // Legacy metadata only; the listing is authoritative.
        assertEquals("USD", created.second.tradingCurrency)
        assertEquals("EUR", repository.observePortfolios().first().single().baseCurrency)
    }

    @Test fun allowsTheSameEconomicInstrumentToHaveAnotherListingAndCurrency() = runBlocking {
        val instrument = com.aportiq.core.domain.InstrumentReference(
            id = "economic-aapl", name = "Apple Inc.", instrumentType = "EQUITY"
        )
        val nasdaq = com.aportiq.core.domain.Listing(
            id = "listing-aapl-nasdaq", instrumentId = instrument.id, mic = "XNAS",
            localSymbol = "AAPL", tradingCurrency = "USD", timezone = "America/New_York",
            calendarId = "XNAS", status = com.aportiq.core.domain.ListingStatus.ACTIVE
        )
        repository.createInstrumentWithListing(instrument, nasdaq)
        val tokyo = com.aportiq.core.domain.Listing(
            id = "listing-aapl-tokyo", instrumentId = instrument.id, mic = "XTKS",
            localSymbol = "AAPL", tradingCurrency = "JPY", timezone = "Asia/Tokyo",
            calendarId = "XTKS", status = com.aportiq.core.domain.ListingStatus.ACTIVE
        )

        repository.registerListing(tokyo)

        assertEquals(listOf("listing-aapl-nasdaq", "listing-aapl-tokyo"),
            repository.listingsForInstrument(instrument.id).map { it.id })
        assertEquals(listOf("USD", "JPY"),
            repository.listingsForInstrument(instrument.id).map { it.tradingCurrency })
    }

    @Test fun rejectsInstrumentListingIdentityMismatchWithoutPersistingEitherRecord() = runBlocking {
        val instrument = com.aportiq.core.domain.InstrumentReference(
            id = "economic-aapl", name = "Apple Inc.", instrumentType = "EQUITY"
        )
        val mismatched = com.aportiq.core.domain.Listing(
            id = "listing-other", instrumentId = "another-instrument", mic = "XNAS",
            localSymbol = "AAPL", tradingCurrency = "USD", timezone = "America/New_York",
            calendarId = "XNAS", status = com.aportiq.core.domain.ListingStatus.ACTIVE
        )

        try {
            repository.createInstrumentWithListing(instrument, mismatched)
            fail("Expected listing/instrument mismatch rejection")
        } catch (_: IllegalArgumentException) { }

        assertEquals(null, database.portfolioDao().getInstrument(instrument.id))
        assertEquals(null, database.portfolioDao().getListing(mismatched.id))
    }


    @Test fun recordsListingAwareUsdTradeInEurPortfolioWithoutUsingPortfolioCurrency() = runBlocking {
        repository.createPortfolio("Cartera EUR", "EUR")
        val portfolio = repository.observePortfolios().first().single()
        val manualAccountId = repository.ensureManualBrokerAccount(portfolio.id)
        val instrument = com.aportiq.core.domain.InstrumentReference(
            id = "economic-us", name = "Example Inc.", instrumentType = "EQUITY"
        )
        val listing = com.aportiq.core.domain.Listing(
            id = "listing-usd", instrumentId = instrument.id, mic = "XNAS",
            localSymbol = "EXMP", tradingCurrency = "USD", timezone = "America/New_York",
            calendarId = "XNAS", status = com.aportiq.core.domain.ListingStatus.ACTIVE
        )
        repository.createInstrumentWithListing(instrument, listing)
        repository.appendEvent(LedgerEventEntity(
            "deposit-usd", portfolio.id, null, "DEPOSIT", "USD", "0", "0", "0", "100", 1,
            brokerAccountId = manualAccountId, accountAttribution = "ACCOUNT"
        ))
        repository.appendEvent(LedgerEventEntity(
            "buy-usd", portfolio.id, instrument.id, "BUY", "USD", "2", "10", "0", "-20", 2,
            brokerAccountId = manualAccountId, accountAttribution = "ACCOUNT",
            listingId = listing.id
        ))

        val buy = repository.ledgerEvents(portfolio.id).single { it.id == "buy-usd" }
        assertEquals("USD", buy.currency)
        assertEquals(listing.id, buy.listingId)
        assertEquals("EUR", portfolio.baseCurrency)
    }


    @Test fun allListingCreationPathsPersistTheSameCanonicalSymbol() = runBlocking {
        val instrument = InstrumentReference(
            id = "instrument-canonical",
            name = "Canonical instrument",
            instrumentType = "equity"
        )
        val initialListing = Listing(
            id = "listing-created-with-instrument",
            instrumentId = instrument.id,
            mic = "XNAS",
            localSymbol = "  aapl ",
            tradingCurrency = "USD",
            timezone = "America/New_York",
            calendarId = "NASDAQ",
            status = ListingStatus.ACTIVE
        )

        val (_, createdListing) = repository.createInstrumentWithListing(instrument, initialListing)
        val separatelyRegistered = repository.registerListing(
            initialListing.copy(id = "listing-registered-later", localSymbol = " aApL ")
        )

        assertEquals("AAPL", createdListing.localSymbol)
        assertEquals(createdListing.localSymbol, separatelyRegistered.localSymbol)
        assertEquals(
            listOf("AAPL", "AAPL"),
            repository.listingsForInstrument(instrument.id).map { it.localSymbol }
        )
    }


    @Test
    fun exposesEveryPortfolioLinkedToABrokerAccountForPaperStateIsolation() = runBlocking {
        repository.createPortfolio("Paper portfolio A", "USD")
        repository.createPortfolio("Paper portfolio B", "USD")
        val portfolios = repository.observePortfolios().first().sortedBy { it.name }
        val account = repository.createManualBrokerAccount(portfolios[0].id, "Shared account")

        assertEquals(listOf(portfolios[0].id), repository.portfoliosForBrokerAccount(account.id))

        database.portfolioDao().linkBrokerAccount(
            PortfolioBrokerAccountCrossRef(portfolios[1].id, account.id)
        )

        assertEquals(
            listOf(portfolios[0].id, portfolios[1].id).sorted(),
            repository.portfoliosForBrokerAccount(account.id)
        )
    }
}

