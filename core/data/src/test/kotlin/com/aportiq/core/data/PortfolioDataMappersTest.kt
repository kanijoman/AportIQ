package com.aportiq.core.data

import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerType
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ListingStatus
import com.aportiq.core.domain.ProviderInstrumentMapping
import com.aportiq.core.domain.ProviderMappingStatus
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class PortfolioDataMappersTest {
    @Test
    fun listingMappingUsesOneCanonicalSymbolRepresentationAndPreservesMetadata() {
        val listing = Listing(
            id = "listing-1",
            instrumentId = "instrument-1",
            mic = "XNAS",
            localSymbol = "  aapl ",
            tradingCurrency = "USD",
            timezone = "America/New_York",
            calendarId = "NASDAQ",
            status = ListingStatus.ACTIVE,
            validFromEpochMillis = 10L,
            validToEpochMillis = 20L
        )

        val entity = listing.toEntity()

        assertEquals("AAPL", entity.localSymbol)
        assertEquals(listing.copy(localSymbol = "AAPL"), entity.toDomain())
    }

    @Test
    fun providerMappingRoundTripsEveryFieldIncludingNullableValidityAndProvenance() {
        val mapping = ProviderInstrumentMapping(
            id = "mapping-1",
            providerId = "provider",
            listingId = "listing-1",
            providerSymbol = "AAPL.US",
            providerExchange = "NASDAQ",
            validFromEpochMillis = 10L,
            validToEpochMillis = 20L,
            verifiedAtEpochMillis = 15L,
            verificationMethod = "MANUAL_REFERENCE_CHECK",
            status = ProviderMappingStatus.VERIFIED
        )

        assertEquals(mapping, mapping.toEntity().toDomain())
    }

    @Test
    fun ledgerEventEntityMappingPreservesAccountListingAndTransferAttribution() {
        val entity = LedgerEventEntity(
            id = "event-1",
            portfolioId = "portfolio-1",
            instrumentId = "instrument-1",
            type = LedgerType.BUY.name,
            currency = "USD",
            quantity = "2.50",
            unitPrice = "10.25",
            fee = "0.75",
            cashAmount = "-26.375",
            occurredAtEpochMillis = 123L,
            reversesEventId = null,
            brokerAccountId = "account-1",
            accountAttribution = AccountAttribution.ACCOUNT.name,
            transferId = "transfer-1",
            reversesTransferId = null,
            listingId = "listing-1"
        )

        val mapped = entity.toDomain()

        assertEquals(LedgerType.BUY, mapped.type)
        assertEquals("USD", mapped.currency)
        assertEquals(BigDecimal("2.50"), mapped.quantity)
        assertEquals(BigDecimal("10.25"), mapped.unitPrice)
        assertEquals(BigDecimal("0.75"), mapped.fee)
        assertEquals(BigDecimal("-26.375"), mapped.cashAmount)
        assertEquals("account-1", mapped.brokerAccountId)
        assertEquals(AccountAttribution.ACCOUNT, mapped.accountAttribution)
        assertEquals("transfer-1", mapped.transferId)
        assertEquals("listing-1", mapped.listingId)
    }
}
