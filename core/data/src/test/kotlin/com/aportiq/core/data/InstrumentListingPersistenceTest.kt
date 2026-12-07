package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.ListingStatus
import com.aportiq.core.domain.ProviderMappingStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class InstrumentListingPersistenceTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var dao: PortfolioDao
    private val portfolioId = "portfolio"
    private val instrumentId = "instrument"

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = database.portfolioDao()
        dao.insertPortfolio(PortfolioEntity(portfolioId, "Multi market", "EUR", 1L))
        dao.insertInstrument(InstrumentEntity(instrumentId, "ABC", "Example", "EUR", "EQUITY"))
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun persistsMultipleListingsForOneInstrumentWithoutInferringCurrencyFromPortfolio() = runBlocking {
        dao.registerListing(listing("nasdaq", "XNAS", "USD"))
        dao.registerListing(listing("tokyo", "XTKS", "JPY"))

        val persisted = dao.getListingsForInstrument(instrumentId)
        assertEquals(listOf("nasdaq", "tokyo"), persisted.map { it.id })
        assertEquals(listOf("USD", "JPY"), persisted.map { it.tradingCurrency })
        assertEquals("EUR", dao.getPortfolio(portfolioId)?.baseCurrency)
    }

    @Test
    fun rejectsListingThatReferencesAnotherInstrument() = runBlocking {
        try {
            dao.registerListing(listing("foreign", "XNAS", "USD").copy(instrumentId = "missing"))
            fail("Expected unknown instrument rejection")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(emptyList<ListingEntity>(), dao.getListingsForInstrument(instrumentId))
    }

    @Test
    fun persistsProviderMappingOnlyForAnExistingListing() = runBlocking {
        dao.registerListing(listing("nasdaq", "XNAS", "USD"))
        val mapping = mapping("nasdaq")

        dao.registerProviderMapping(mapping)

        assertEquals(listOf(mapping), dao.getProviderMappingsForListing("nasdaq"))
        try {
            dao.registerProviderMapping(mapping.copy(id = "missing-listing", listingId = "unknown"))
            fail("Expected unknown listing rejection")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(listOf(mapping), dao.getProviderMappingsForListing("nasdaq"))
    }

    @Test
    fun persistsUnverifiedMappingWithoutTreatingItAsTrusted() = runBlocking {
        dao.registerListing(listing("nasdaq", "XNAS", "USD"))
        val unverified = mapping("nasdaq").copy(
            status = ProviderMappingStatus.UNVERIFIED.name,
            verifiedAtEpochMillis = null,
            verificationMethod = ""
        )

        dao.registerProviderMapping(unverified)

        assertEquals(ProviderMappingStatus.UNVERIFIED.name,
            dao.getProviderMappingsForListing("nasdaq").single().status)
    }

    @Test
    fun ledgerTradePersistsExplicitListingAndUsesItsTradingCurrency() = runBlocking {
        dao.registerListing(listing("tokyo", "XTKS", "JPY"))
        dao.ensureManualBrokerAccount(portfolioId)
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "deposit-jpy", portfolioId = portfolioId, instrumentId = null,
                type = "DEPOSIT", currency = "JPY", quantity = "0", unitPrice = "0",
                fee = "0", cashAmount = "10000", occurredAtEpochMillis = 1L,
                brokerAccountId = "manual-$portfolioId",
            )
        )
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "buy-jpy", portfolioId = portfolioId, instrumentId = instrumentId,
                type = "BUY", currency = "JPY", quantity = "1", unitPrice = "1000",
                fee = "0", cashAmount = "-1000", occurredAtEpochMillis = 2L,
                brokerAccountId = "manual-$portfolioId",
                brokerAccountId = "manual-$portfolioId",
                listingId = "tokyo"
            )
        )

        assertEquals("tokyo", dao.getLedgerEvent("buy-jpy")?.listingId)
        assertEquals("JPY", dao.getLedgerEvent("buy-jpy")?.currency)
    }

    @Test
    fun rejectsTradeWhenListingBelongsToAnotherInstrumentOrCurrencyDiffers() = runBlocking {
        dao.registerListing(listing("nasdaq", "XNAS", "USD"))
        dao.ensureManualBrokerAccount(portfolioId)
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "deposit-usd", portfolioId = portfolioId, instrumentId = null,
                type = "DEPOSIT", currency = "USD", quantity = "0", unitPrice = "0",
                fee = "0", cashAmount = "1000", occurredAtEpochMillis = 1L,
                brokerAccountId = "manual-$portfolioId",
            )
        )
        val base = LedgerEventEntity(
            id = "bad-trade", portfolioId = portfolioId, instrumentId = instrumentId,
            type = "BUY", currency = "EUR", quantity = "1", unitPrice = "10",
            fee = "0", cashAmount = "-10", occurredAtEpochMillis = 2L,
            brokerAccountId = "manual-$portfolioId",
            listingId = "nasdaq"
        )

        try {
            dao.appendValidatedLedgerEvent(base)
            fail("Expected listing currency mismatch")
        } catch (_: IllegalArgumentException) {
        }
        try {
            dao.appendValidatedLedgerEvent(base.copy(id = "foreign-trade", instrumentId = "another"))
            fail("Expected listing instrument mismatch")
        } catch (_: IllegalArgumentException) {
        }
        assertNull(dao.getLedgerEvent("bad-trade"))
        assertNull(dao.getLedgerEvent("foreign-trade"))
    }

    @Test
    fun rejectsTradeAgainstInactiveListing() = runBlocking {
        dao.registerListing(
            listing("inactive", "XNAS", "USD").copy(status = ListingStatus.DELISTED.name)
        )
        dao.ensureManualBrokerAccount(portfolioId)
        dao.appendValidatedLedgerEvent(
            LedgerEventEntity(
                id = "deposit", portfolioId = portfolioId, instrumentId = null,
                type = "DEPOSIT", currency = "USD", quantity = "0", unitPrice = "0",
                fee = "0", cashAmount = "100", occurredAtEpochMillis = 1L,
                brokerAccountId = "manual-$portfolioId",
            )
        )
        val trade = LedgerEventEntity(
            id = "inactive-trade", portfolioId = portfolioId, instrumentId = instrumentId,
            type = "BUY", currency = "USD", quantity = "1", unitPrice = "10",
            fee = "0", cashAmount = "-10", occurredAtEpochMillis = 2L,
            brokerAccountId = "manual-$portfolioId",
            listingId = "inactive"
        )

        try {
            dao.appendValidatedLedgerEvent(trade)
            fail("Expected inactive listing rejection")
        } catch (_: IllegalArgumentException) {
        }
        assertNull(dao.getLedgerEvent("inactive-trade"))
    }

    private fun listing(id: String, mic: String, currency: String) = ListingEntity(
        id = id,
        instrumentId = instrumentId,
        mic = mic,
        localSymbol = "ABC",
        tradingCurrency = currency,
        timezone = if (mic == "XTKS") "Asia/Tokyo" else "America/New_York",
        calendarId = mic,
        status = ListingStatus.ACTIVE.name
    )

    private fun mapping(listingId: String) = ProviderInstrumentMappingEntity(
        id = "mapping-$listingId",
        providerId = "market-provider",
        listingId = listingId,
        providerSymbol = "ABC.US",
        providerExchange = null,
        verifiedAtEpochMillis = 1L,
        verificationMethod = "MANUAL_REFERENCE_CHECK",
        status = ProviderMappingStatus.VERIFIED.name
    )
}
